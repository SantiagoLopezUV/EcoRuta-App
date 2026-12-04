-- RPC para consultar publicaciones disponibles cercanas al reciclador autenticado
-- Verifica que el reciclador esté aprobado y no tenga cambio obligatorio de contraseña pendiente

CREATE OR REPLACE FUNCTION public.get_nearby_available_listings(
  p_recycler_lat double precision DEFAULT NULL,
  p_recycler_lng double precision DEFAULT NULL,
  p_radius_meters double precision DEFAULT 10000,
  p_material_type text DEFAULT NULL
)
RETURNS TABLE (
  id uuid,
  owner_id uuid,
  material_type text,
  quantity_category text,
  location text,
  status text,
  address text,
  neighborhood text,
  photo_url text,
  created_at timestamptz,
  updated_at timestamptz,
  distance_meters double precision
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path TO 'public', 'extensions', 'auth'
AS $$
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
      AND (v_material_filter IS NULL OR lower(l.material_type) = lower(v_material_filter))
    ORDER BY l.created_at DESC;
  END IF;
END;
$$;

REVOKE ALL ON FUNCTION public.get_nearby_available_listings(double precision, double precision, double precision, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_nearby_available_listings(double precision, double precision, double precision, text) TO authenticated, service_role;
