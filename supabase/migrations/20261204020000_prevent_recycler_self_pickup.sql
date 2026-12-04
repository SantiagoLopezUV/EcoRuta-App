-- Migración antifraude para impedir que un usuario con rol ciudadano y reciclador
-- consulte, reserve o valide sus propias publicaciones de material reciclable

-- Excluye las publicaciones propias del reciclador en la consulta de entregas cercanas
CREATE OR REPLACE FUNCTION public.get_nearby_available_listings(
  p_recycler_lat double precision DEFAULT NULL::double precision,
  p_recycler_lng double precision DEFAULT NULL::double precision,
  p_radius_meters double precision DEFAULT 10000,
  p_material_type text DEFAULT NULL::text
)
RETURNS TABLE(
  id uuid,
  owner_id uuid,
  material_type text,
  quantity_category text,
  location text,
  status text,
  address text,
  neighborhood text,
  photo_url text,
  created_at timestamp with time zone,
  updated_at timestamp with time zone,
  distance_meters double precision
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path TO 'public', 'extensions', 'auth'
AS $function$
DECLARE
  v_user_id uuid := auth.uid();
  v_must_change_password boolean;
  v_is_approved boolean;
  v_origin geography;
  v_material_filter text := NULLIF(TRIM(p_material_type), '');
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión para consultar entregas disponibles.';
  END IF;

  SELECT p.must_change_password
    INTO v_must_change_password
  FROM public.profiles p
  WHERE p.id = v_user_id;

  IF NOT FOUND OR COALESCE(v_must_change_password, true) THEN
    RAISE EXCEPTION 'Debe cambiar su contraseña temporal antes de consultar entregas disponibles.';
  END IF;

  SELECT EXISTS (
    SELECT 1
    FROM public.recyclers r
    WHERE r.profile_id = v_user_id
      AND r.status = 'aprobado'
  ) INTO v_is_approved;

  IF NOT v_is_approved THEN
    RAISE EXCEPTION 'Solo los recicladores aprobados pueden consultar entregas cercanas.';
  END IF;

  IF p_recycler_lat IS NOT NULL AND p_recycler_lng IS NOT NULL THEN
    v_origin := ST_SetSRID(ST_MakePoint(p_recycler_lng, p_recycler_lat), 4326)::geography;

    RETURN QUERY
    SELECT
      l.id,
      l.owner_id,
      l.material_type,
      l.quantity_category,
      ST_AsEWKT(l.location::geometry) AS location,
      l.status,
      l.address,
      l.neighborhood,
      l.photo_url,
      l.created_at,
      l.updated_at,
      ST_Distance(l.location, v_origin) AS distance_meters
    FROM public.recyclable_material_listings l
    WHERE l.status = 'disponible'
      AND l.owner_id <> v_user_id
      AND (v_material_filter IS NULL OR lower(l.material_type) = lower(v_material_filter))
      AND (
        p_radius_meters IS NULL
        OR p_radius_meters <= 0
        OR ST_DWithin(l.location, v_origin, p_radius_meters)
      )
    ORDER BY distance_meters ASC, l.created_at DESC;
  ELSE
    RETURN QUERY
    SELECT
      l.id,
      l.owner_id,
      l.material_type,
      l.quantity_category,
      ST_AsEWKT(l.location::geometry) AS location,
      l.status,
      l.address,
      l.neighborhood,
      l.photo_url,
      l.created_at,
      l.updated_at,
      NULL::double precision AS distance_meters
    FROM public.recyclable_material_listings l
    WHERE l.status = 'disponible'
      AND l.owner_id <> v_user_id
      AND (v_material_filter IS NULL OR lower(l.material_type) = lower(v_material_filter))
    ORDER BY l.created_at DESC;
  END IF;
END;
$function$;

--Impide que un reciclador reserve su propia publicación de material
CREATE OR REPLACE FUNCTION public.reserve_material_listing(
  p_listing_id uuid
)
RETURNS json
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
DECLARE
  v_recycler_id uuid := auth.uid();
  v_listing record;
  v_pickup_id uuid;
  v_qr_code text;
  v_expires_at timestamptz := now() + interval '24 hours';
BEGIN
  IF v_recycler_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión para reservar una entrega.';
  END IF;

  IF NOT public.is_approved_recycler(v_recycler_id) THEN
    RAISE EXCEPTION 'Solo los recicladores aprobados pueden reservar material.';
  END IF;

  SELECT * INTO v_listing
  FROM public.recyclable_material_listings
  WHERE id = p_listing_id
  FOR UPDATE;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'La publicación de material no existe.';
  END IF;

  IF v_listing.owner_id = v_recycler_id THEN
    RAISE EXCEPTION 'No puedes reservar ni recolectar tu propia publicación de material.';
  END IF;

  IF v_listing.status <> 'disponible' THEN
    RAISE EXCEPTION 'Esta publicación ya no se encuentra disponible (estado actual: %).', v_listing.status;
  END IF;

  v_qr_code := 'ECO-PKP-' || upper(substr(md5(random()::text || clock_timestamp()::text), 1, 8));

  INSERT INTO public.recycler_pickups (
    listing_id,
    recycler_id,
    qr_code,
    qr_expires_at,
    status
  )
  VALUES (
    p_listing_id,
    v_recycler_id,
    v_qr_code,
    v_expires_at,
    'pendiente'
  )
  RETURNING id INTO v_pickup_id;

  RETURN json_build_object(
    'success', true,
    'pickup_id', v_pickup_id,
    'listing_id', p_listing_id,
    'qr_code', v_qr_code,
    'qr_expires_at', v_expires_at,
    'message', 'Recolección reservada exitosamente.'
  );
END;
$function$;

--Impide validar entregas propias o ajenas y bloquea la fila para evitar doble acreditación
CREATE OR REPLACE FUNCTION public.validate_and_credit_pickup(
  p_pickup_id uuid,
  p_scanned_qr text,
  p_recycler_lat numeric,
  p_recycler_lng numeric,
  p_confirmed_volume_category text
)
RETURNS json
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'extensions', 'auth'
AS $function$
DECLARE
  v_user_id uuid := auth.uid();
  v_pickup record;
  v_listing record;
  v_recycler_loc geography;
  v_points_to_award int;
  v_multiplier int;
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión para validar una entrega.';
  END IF;

  -- Buscar y bloquear la orden de recolección
  SELECT * INTO v_pickup
  FROM public.recycler_pickups
  WHERE id = p_pickup_id
  FOR UPDATE;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'La orden de recolección no existe.';
  END IF;

  IF v_pickup.recycler_id <> v_user_id THEN
    RAISE EXCEPTION 'Solo el reciclador asignado a esta recolección puede validarla.';
  END IF;

  -- Validar estado y código QR
  IF v_pickup.status <> 'pendiente' THEN
    RAISE EXCEPTION 'Esta entrega ya fue procesada o cancelada.';
  END IF;

  IF v_pickup.qr_code <> p_scanned_qr THEN
    RAISE EXCEPTION 'El código QR escaneado es inválido.';
  END IF;

  IF NOW() > v_pickup.qr_expires_at THEN
    RAISE EXCEPTION 'El código QR ha expirado.';
  END IF;

  -- C. Validar que el reciclador no sea el mismo dueño y comprobar geocerca de 100 m
  SELECT * INTO v_listing
  FROM public.recyclable_material_listings
  WHERE id = v_pickup.listing_id
  FOR UPDATE;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'La publicación de material asociada no existe.';
  END IF;

  IF v_listing.owner_id = v_pickup.recycler_id THEN
    RAISE EXCEPTION 'No puedes validar ni acreditar EcoPuntos sobre tu propia publicación.';
  END IF;

  v_recycler_loc := ST_SetSRID(ST_MakePoint(p_recycler_lng, p_recycler_lat), 4326)::geography;

  IF ST_Distance(v_listing.location, v_recycler_loc) > 100 THEN
    RAISE EXCEPTION 'Ubicación no verificada: Debe estar a menos de 100m de la entrega.';
  END IF;

  --Calcular puntos según categoría de volumen
  v_multiplier := CASE p_confirmed_volume_category
    WHEN 'alto' THEN 3
    WHEN 'medio' THEN 2
    ELSE 1
  END;
  v_points_to_award := 10 * v_multiplier;

  -- Actualizar estado de la recolección
  UPDATE public.recycler_pickups
  SET status = 'completado',
      geolocation_verified = true,
      confirmed_volume_category = p_confirmed_volume_category
  WHERE id = p_pickup_id;

  --Marcar la publicación como completada
  UPDATE public.recyclable_material_listings
  SET status = 'completado'
  WHERE id = v_pickup.listing_id;

  --Registrar la transacción de EcoPuntos
  INSERT INTO public.ecopoints_transactions (citizen_id, points, reason_code, pickup_id)
  VALUES (v_listing.owner_id, v_points_to_award, 'entrega_material', p_pickup_id);

  RETURN json_build_object(
    'success', true,
    'points_awarded', v_points_to_award,
    'message', 'Entrega validada y EcoPuntos acreditados exitosamente.'
  );
END;
$function$;

--Refuerza también la política RLS de inserción directa sobre recycler_pickups
DROP POLICY IF EXISTS "Recicladores aprobados crean ordenes de recoleccion" ON public.recycler_pickups;
CREATE POLICY "Recicladores aprobados crean ordenes de recoleccion" ON public.recycler_pickups
  FOR INSERT TO authenticated
  WITH CHECK (
    auth.uid() = recycler_id
    AND public.is_approved_recycler(auth.uid())
    AND EXISTS (
      SELECT 1
      FROM public.recyclable_material_listings l
      WHERE l.id = recycler_pickups.listing_id
        AND l.owner_id <> auth.uid()
        AND l.status = 'disponible'
    )
  );

GRANT EXECUTE ON FUNCTION public.get_nearby_available_listings(double precision, double precision, double precision, text) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.reserve_material_listing(uuid) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.validate_and_credit_pickup(uuid, text, numeric, numeric, text) TO authenticated, service_role;
