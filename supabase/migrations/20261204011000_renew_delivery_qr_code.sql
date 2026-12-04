-- RPC para obtener o regenerar el código QR dinámico de entrega, vigencia de 5 minutos
-- Corrige la renovación de códigos vencidos cuando el ciudadano solicita un nuevo QR

CREATE OR REPLACE FUNCTION public.get_or_renew_delivery_qr(
  p_listing_id uuid,
  p_force_renew boolean DEFAULT false
)
RETURNS json
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $$
DECLARE
  v_user_id uuid := auth.uid();
  v_owner_id uuid;
  v_pickup record;
  v_qr_code text;
  v_expires_at timestamptz;
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión para solicitar el código QR de entrega.';
  END IF;

  SELECT l.owner_id
    INTO v_owner_id
  FROM public.recyclable_material_listings l
  WHERE l.id = p_listing_id;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'La publicación de material no existe.';
  END IF;

  IF v_owner_id <> v_user_id THEN
    RAISE EXCEPTION 'No tiene permisos para gestionar el código QR de esta publicación.';
  END IF;

  SELECT *
    INTO v_pickup
  FROM public.recycler_pickups rp
  WHERE rp.listing_id = p_listing_id
    AND rp.status = 'pendiente'
  ORDER BY rp.created_at DESC
  LIMIT 1
  FOR UPDATE;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'No se encontró una orden de recolección activa para la publicación solicitada.';
  END IF;

  -- Regenera el token si el usuario lo solicita, si ya expiró o si excede la ventana dinámica de 5 minutos
  IF p_force_renew
     OR v_pickup.qr_expires_at <= now()
     OR v_pickup.qr_expires_at > now() + interval '5 minutes' THEN
    v_qr_code := 'ECO-PKP-' || upper(substr(md5(random()::text || clock_timestamp()::text || v_pickup.id::text), 1, 8));
    v_expires_at := now() + interval '5 minutes';

    UPDATE public.recycler_pickups
    SET qr_code = v_qr_code,
        qr_expires_at = v_expires_at
    WHERE id = v_pickup.id;
  ELSE
    v_qr_code := v_pickup.qr_code;
    v_expires_at := v_pickup.qr_expires_at;
  END IF;

  RETURN json_build_object(
    'id', v_pickup.id,
    'listing_id', v_pickup.listing_id,
    'recycler_id', v_pickup.recycler_id,
    'qr_code', v_qr_code,
    'qr_expires_at', v_expires_at,
    'status', v_pickup.status
  );
END;
$$;

REVOKE ALL ON FUNCTION public.get_or_renew_delivery_qr(uuid, boolean) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.get_or_renew_delivery_qr(uuid, boolean) TO authenticated, service_role;
