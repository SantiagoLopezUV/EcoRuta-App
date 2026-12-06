
-- Alertas automáticas de proximidad del camión recolector, Realtime en notifications y webhook push
-- Evalúa suscripciones de radar activas dentro del radio del camión y registra una alerta única por pasada
CREATE OR REPLACE FUNCTION public.evaluate_route_proximity_alerts(
  p_route_id uuid,
  p_pass_id uuid,
  p_truck_point geography,
  p_local_area_id uuid
)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public'
AS $function$
DECLARE
  v_alerts_count integer := 0;
  v_route_area_name text;
BEGIN
  IF p_route_id IS NULL OR p_pass_id IS NULL OR p_truck_point IS NULL THEN
    RETURN 0;
  END IF;

  SELECT la.name INTO v_route_area_name
  FROM public.local_areas la
  WHERE la.id = p_local_area_id;

  WITH matched AS (
    SELECT DISTINCT ON (rs.citizen_id)
      rs.citizen_id,
      rs.local_area_id AS sub_local_area_id,
      rs.name AS sub_area_name,
      ROUND(ST_Distance(rs.center_location, p_truck_point))::integer AS distance_meters
    FROM public.radar_subscriptions rs
    WHERE rs.is_active = true
      AND rs.center_location IS NOT NULL
      AND ST_DWithin(rs.center_location, p_truck_point, rs.radius_meters)
    ORDER BY rs.citizen_id, ST_Distance(rs.center_location, p_truck_point) ASC
  ),
  inserted_alerts AS (
    INSERT INTO public.route_proximity_alerts_sent (route_id, pass_id, citizen_id, distance_meters)
    SELECT p_route_id, p_pass_id, m.citizen_id, m.distance_meters
    FROM matched m
    ON CONFLICT (route_id, pass_id, citizen_id) DO NOTHING
    RETURNING citizen_id, distance_meters
  ),
  inserted_notifications AS (
    INSERT INTO public.notifications (profile_id, title, body, type, data)
    SELECT
      ia.citizen_id,
      'El camión recolector está cerca',
      'El camión se encuentra a ' || ia.distance_meters || ' m de tu punto en ' || COALESCE(NULLIF(btrim(m.sub_area_name), ''), v_route_area_name, 'tu barrio') || '. Prepara tus residuos.',
      'radar_alerta',
      jsonb_build_object(
        'route_id', p_route_id,
        'local_area_id', COALESCE(m.sub_local_area_id, p_local_area_id),
        'distance_meters', ia.distance_meters,
        'pass_id', p_pass_id
      )
    FROM inserted_alerts ia
    JOIN matched m ON m.citizen_id = ia.citizen_id
    RETURNING id
  )
  SELECT count(*) INTO v_alerts_count FROM inserted_notifications;

  RETURN v_alerts_count;
END;
$function$;

REVOKE ALL ON FUNCTION public.evaluate_route_proximity_alerts(uuid, uuid, geography, uuid) FROM PUBLIC, anon, authenticated;
GRANT EXECUTE ON FUNCTION public.evaluate_route_proximity_alerts(uuid, uuid, geography, uuid) TO service_role;

-- Dispara evaluación de geocercas automáticamente cuando cambia la ubicación o estado de una ruta en curso
CREATE OR REPLACE FUNCTION public.trg_routes_evaluate_proximity()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public'
AS $function$
DECLARE
  v_pass_id uuid;
BEGIN
  IF NEW.status = 'en_curso'
     AND NEW.current_location IS NOT NULL
     AND (
       OLD.current_location IS DISTINCT FROM NEW.current_location
       OR OLD.status IS DISTINCT FROM NEW.status
     )
  THEN
    v_pass_id := COALESCE(NEW.active_pass_id, NEW.id);
    PERFORM public.evaluate_route_proximity_alerts(
      NEW.id,
      v_pass_id,
      NEW.current_location,
      NEW.local_area_id
    );
  END IF;

  RETURN NEW;
END;
$function$;

DROP TRIGGER IF EXISTS trg_routes_proximity_alert ON public.routes;
CREATE TRIGGER trg_routes_proximity_alert
  AFTER UPDATE OF current_location, status ON public.routes
  FOR EACH ROW
  EXECUTE FUNCTION public.trg_routes_evaluate_proximity();

-- Actualiza driver_start_route para usar el tipo válido radar_alerta a través del disparador de proximidad
CREATE OR REPLACE FUNCTION public.driver_start_route(
  p_route_id uuid,
  p_lat double precision,
  p_lng double precision
)
RETURNS json
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public'
AS $function$
DECLARE
  v_actor_id uuid := (select auth.uid());
  v_route record;
  v_pass_id uuid := gen_random_uuid();
  v_truck_point geography := ST_SetSRID(ST_MakePoint(p_lng, p_lat), 4326)::geography;
  v_alerts_count integer := 0;
BEGIN
  IF v_actor_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión como chofer para activar una ruta.';
  END IF;

  SELECT * INTO v_route
  FROM public.routes
  WHERE id = p_route_id
  FOR UPDATE;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'La ruta solicitada no existe.';
  END IF;

  IF NOT (
    v_route.assigned_driver_id = v_actor_id
    OR v_route.driver_id = v_actor_id
    OR public.is_company_operator(v_route.company_id, v_actor_id)
    OR public.is_company_owner(v_route.company_id, v_actor_id)
    OR public.is_admin(v_actor_id)
  ) THEN
    RAISE EXCEPTION 'No tiene permisos para iniciar esta ruta.';
  END IF;

  UPDATE public.routes
  SET
    status = 'en_curso',
    started_at = now(),
    completed_at = NULL,
    active_pass_id = v_pass_id,
    current_location = v_truck_point,
    last_location_at = now(),
    updated_at = now()
  WHERE id = p_route_id;

  SELECT count(*) INTO v_alerts_count
  FROM public.route_proximity_alerts_sent
  WHERE route_id = p_route_id
    AND pass_id = v_pass_id;

  RETURN json_build_object(
    'success', true,
    'route_id', p_route_id,
    'status', 'en_curso',
    'pass_id', v_pass_id,
    'lat', p_lat,
    'lng', p_lng,
    'alerts_triggered', v_alerts_count
  );
END;
$function$;

GRANT EXECUTE ON FUNCTION public.driver_start_route(uuid, double precision, double precision) TO authenticated, service_role;

-- Actualiza driver_update_route_location para usar el tipo válido radar_alerta a través del disparador de proximidad
CREATE OR REPLACE FUNCTION public.driver_update_route_location(
  p_route_id uuid,
  p_lat double precision,
  p_lng double precision
)
RETURNS json
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public'
AS $function$
DECLARE
  v_actor_id uuid := (select auth.uid());
  v_route record;
  v_pass_id uuid;
  v_truck_point geography := ST_SetSRID(ST_MakePoint(p_lng, p_lat), 4326)::geography;
  v_alerts_before integer := 0;
  v_alerts_after integer := 0;
BEGIN
  IF v_actor_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión como chofer para reportar ubicación.';
  END IF;

  SELECT * INTO v_route
  FROM public.routes
  WHERE id = p_route_id
  FOR UPDATE;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'La ruta solicitada no existe.';
  END IF;

  IF v_route.status <> 'en_curso' THEN
    RAISE EXCEPTION 'La ruta debe estar en curso para actualizar su ubicación.';
  END IF;

  IF NOT (
    v_route.assigned_driver_id = v_actor_id
    OR v_route.driver_id = v_actor_id
    OR public.is_company_operator(v_route.company_id, v_actor_id)
    OR public.is_company_owner(v_route.company_id, v_actor_id)
    OR public.is_admin(v_actor_id)
  ) THEN
    RAISE EXCEPTION 'No tiene permisos para actualizar esta ruta.';
  END IF;

  v_pass_id := COALESCE(v_route.active_pass_id, gen_random_uuid());

  SELECT count(*) INTO v_alerts_before
  FROM public.route_proximity_alerts_sent
  WHERE route_id = p_route_id
    AND pass_id = v_pass_id;

  UPDATE public.routes
  SET
    active_pass_id = v_pass_id,
    current_location = v_truck_point,
    last_location_at = now(),
    updated_at = now()
  WHERE id = p_route_id;

  SELECT count(*) INTO v_alerts_after
  FROM public.route_proximity_alerts_sent
  WHERE route_id = p_route_id
    AND pass_id = v_pass_id;

  RETURN json_build_object(
    'success', true,
    'route_id', p_route_id,
    'pass_id', v_pass_id,
    'lat', p_lat,
    'lng', p_lng,
    'alerts_triggered', GREATEST(v_alerts_after - v_alerts_before, 0)
  );
END;
$function$;

GRANT EXECUTE ON FUNCTION public.driver_update_route_location(uuid, double precision, double precision) TO authenticated, service_role;

-- Habilita Supabase Realtime en public.notifications para refresco inmediato dentro de la app
ALTER TABLE public.notifications REPLICA IDENTITY FULL;

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_publication WHERE pubname = 'supabase_realtime') THEN
    IF NOT EXISTS (
      SELECT 1
      FROM pg_publication_tables
      WHERE pubname = 'supabase_realtime'
        AND schemaname = 'public'
        AND tablename = 'notifications'
    ) THEN
      ALTER PUBLICATION supabase_realtime ADD TABLE public.notifications;
    END IF;
  END IF;
END $$;

-- Invoca la Edge Function send-push-notification cada vez que se inserta una notificación en la base de datos
DO $$
BEGIN
  IF to_regprocedure('supabase_functions.http_request()') IS NOT NULL THEN
    DROP TRIGGER IF EXISTS notify_push_on_notification_insert ON public.notifications;
    CREATE TRIGGER notify_push_on_notification_insert
      AFTER INSERT ON public.notifications
      FOR EACH ROW
      EXECUTE FUNCTION supabase_functions.http_request(
        'https://xcnuqxqjdtclbzrhpqib.supabase.co/functions/v1/send-push-notification',
        'POST',
        '{"Content-type":"application/json","x-webhook-secret":"ecoruta_hook_2026_tulua"}',
        '{}',
        '5000'
      );
  END IF;
END $$;
