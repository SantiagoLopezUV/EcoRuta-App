-- Rutas ordinarias por barrio, seguimiento en vivo del camión y radar de proximidad persistente

-- Radio por defecto del radar ciudadano en 500 metros
ALTER TABLE public.citizens
  ALTER COLUMN notification_radius_meters SET DEFAULT 500;

-- Vinculación de puntos de recolección con el catálogo territorial e índices espaciales
ALTER TABLE public.collection_points
  ADD COLUMN IF NOT EXISTS local_area_id uuid;

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint WHERE conname = 'collection_points_local_area_id_fkey'
  ) THEN
    ALTER TABLE public.collection_points
      ADD CONSTRAINT collection_points_local_area_id_fkey
      FOREIGN KEY (local_area_id) REFERENCES public.local_areas(id)
      ON UPDATE CASCADE ON DELETE SET NULL;
  END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_collection_points_local_area_id
  ON public.collection_points USING btree (local_area_id);

CREATE INDEX IF NOT EXISTS idx_collection_points_location_gist
  ON public.collection_points USING gist (location);

-- Horario por barrio, ubicación en vivo del camión e identificador de pasada en routes
ALTER TABLE public.routes
  ALTER COLUMN created_by DROP NOT NULL;

ALTER TABLE public.routes
  ADD COLUMN IF NOT EXISTS local_area_id uuid,
  ADD COLUMN IF NOT EXISTS route_name text,
  ADD COLUMN IF NOT EXISTS service_days integer[] NOT NULL DEFAULT ARRAY[1, 3, 5],
  ADD COLUMN IF NOT EXISTS start_minute integer NOT NULL DEFAULT 360,
  ADD COLUMN IF NOT EXISTS end_minute integer NOT NULL DEFAULT 720,
  ADD COLUMN IF NOT EXISTS current_location geography(Point, 4326),
  ADD COLUMN IF NOT EXISTS last_location_at timestamptz,
  ADD COLUMN IF NOT EXISTS active_pass_id uuid;

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint WHERE conname = 'routes_local_area_id_fkey'
  ) THEN
    ALTER TABLE public.routes
      ADD CONSTRAINT routes_local_area_id_fkey
      FOREIGN KEY (local_area_id) REFERENCES public.local_areas(id)
      ON UPDATE CASCADE ON DELETE SET NULL;
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint WHERE conname = 'routes_start_minute_check'
  ) THEN
    ALTER TABLE public.routes
      ADD CONSTRAINT routes_start_minute_check
      CHECK (start_minute BETWEEN 0 AND 1439);
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint WHERE conname = 'routes_end_minute_check'
  ) THEN
    ALTER TABLE public.routes
      ADD CONSTRAINT routes_end_minute_check
      CHECK (end_minute BETWEEN 1 AND 1440 AND end_minute > start_minute);
  END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_routes_local_area_id
  ON public.routes USING btree (local_area_id);

CREATE INDEX IF NOT EXISTS idx_routes_type_status
  ON public.routes USING btree (route_type, status);

CREATE INDEX IF NOT EXISTS idx_routes_assigned_driver_id
  ON public.routes USING btree (assigned_driver_id);

CREATE INDEX IF NOT EXISTS idx_routes_current_location_gist
  ON public.routes USING gist (current_location);

-- Índices de llave foránea y ordenamiento de paradas en route_points
CREATE INDEX IF NOT EXISTS idx_route_points_route_sequence
  ON public.route_points USING btree (route_id, sequence_order);

CREATE INDEX IF NOT EXISTS idx_route_points_point_id
  ON public.route_points USING btree (point_id);

-- Vinculación de suscripciones de radar con local_areas y unicidad por ciudadano y barrio
ALTER TABLE public.radar_subscriptions
  ADD COLUMN IF NOT EXISTS local_area_id uuid;

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_constraint WHERE conname = 'radar_subscriptions_local_area_id_fkey'
  ) THEN
    ALTER TABLE public.radar_subscriptions
      ADD CONSTRAINT radar_subscriptions_local_area_id_fkey
      FOREIGN KEY (local_area_id) REFERENCES public.local_areas(id)
      ON UPDATE CASCADE ON DELETE CASCADE;
  END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_radar_subscriptions_citizen_id
  ON public.radar_subscriptions USING btree (citizen_id);

CREATE INDEX IF NOT EXISTS idx_radar_subscriptions_local_area_id
  ON public.radar_subscriptions USING btree (local_area_id);

CREATE INDEX IF NOT EXISTS idx_radar_subscriptions_active_location_gist
  ON public.radar_subscriptions USING gist (center_location)
  WHERE is_active = true;

CREATE UNIQUE INDEX IF NOT EXISTS uq_radar_subscriptions_citizen_local_area
  ON public.radar_subscriptions (citizen_id, local_area_id)
  WHERE local_area_id IS NOT NULL;

-- Registro de deduplicación para emitir una sola alerta de proximidad por pasada del camión
CREATE TABLE IF NOT EXISTS public.route_proximity_alerts_sent (
  id uuid DEFAULT gen_random_uuid() NOT NULL PRIMARY KEY,
  route_id uuid NOT NULL REFERENCES public.routes(id) ON DELETE CASCADE,
  pass_id uuid NOT NULL,
  citizen_id uuid NOT NULL REFERENCES public.profiles(id) ON DELETE CASCADE,
  distance_meters integer NOT NULL CHECK (distance_meters >= 0),
  sent_at timestamptz DEFAULT now() NOT NULL,
  CONSTRAINT uq_route_proximity_alerts_pass UNIQUE (route_id, pass_id, citizen_id)
);

CREATE INDEX IF NOT EXISTS idx_route_proximity_alerts_route_pass
  ON public.route_proximity_alerts_sent USING btree (route_id, pass_id);

CREATE INDEX IF NOT EXISTS idx_route_proximity_alerts_citizen_id
  ON public.route_proximity_alerts_sent USING btree (citizen_id);

ALTER TABLE public.route_proximity_alerts_sent ENABLE ROW LEVEL SECURITY;

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_policies
    WHERE schemaname = 'public'
      AND tablename = 'route_proximity_alerts_sent'
      AND policyname = 'Ciudadanos ven sus propias alertas de proximidad enviadas'
  ) THEN
    CREATE POLICY "Ciudadanos ven sus propias alertas de proximidad enviadas"
      ON public.route_proximity_alerts_sent
      FOR SELECT
      TO authenticated
      USING ((select auth.uid()) = citizen_id);
  END IF;
END $$;

GRANT SELECT ON TABLE public.route_proximity_alerts_sent TO authenticated;
GRANT ALL ON TABLE public.route_proximity_alerts_sent TO service_role;

-- Publicación Realtime sobre routes para seguimiento en vivo del camión
ALTER TABLE public.routes REPLICA IDENTITY FULL;

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM pg_publication WHERE pubname = 'supabase_realtime') THEN
    IF NOT EXISTS (
      SELECT 1
      FROM pg_publication_tables
      WHERE pubname = 'supabase_realtime'
        AND schemaname = 'public'
        AND tablename = 'routes'
    ) THEN
      ALTER PUBLICATION supabase_realtime ADD TABLE public.routes;
    END IF;
  END IF;
END $$;

-- Consulta rutas activas, horario, ubicación en vivo y paradas ordenadas para un barrio
CREATE OR REPLACE FUNCTION public.get_active_routes_by_neighborhood(
  p_local_area_id uuid
)
RETURNS TABLE(
  route_id uuid,
  route_name text,
  route_type text,
  status text,
  route_date date,
  local_area_id uuid,
  neighborhood_name text,
  service_days integer[],
  start_minute integer,
  end_minute integer,
  current_lat double precision,
  current_lng double precision,
  last_location_at timestamptz,
  points jsonb
)
LANGUAGE sql
STABLE
SECURITY INVOKER
SET search_path TO 'public'
AS $function$
  SELECT
    r.id AS route_id,
    COALESCE(NULLIF(btrim(r.route_name), ''), 'Ruta ordinaria · ' || COALESCE(la.name, 'Tuluá')) AS route_name,
    r.route_type,
    r.status,
    r.route_date,
    COALESCE(r.local_area_id, p_local_area_id) AS local_area_id,
    COALESCE(la.name, '') AS neighborhood_name,
    r.service_days,
    r.start_minute,
    r.end_minute,
    CASE WHEN r.current_location IS NOT NULL THEN ST_Y(r.current_location::geometry) ELSE NULL END AS current_lat,
    CASE WHEN r.current_location IS NOT NULL THEN ST_X(r.current_location::geometry) ELSE NULL END AS current_lng,
    r.last_location_at,
    COALESCE(
      (
        SELECT jsonb_agg(
          jsonb_build_object(
            'point_id', cp.id,
            'sequence_order', rp.sequence_order,
            'label', cp.label,
            'lat', ST_Y(cp.location::geometry),
            'lng', ST_X(cp.location::geometry),
            'visited', rp.visited,
            'visited_at', rp.visited_at
          )
          ORDER BY rp.sequence_order ASC
        )
        FROM public.route_points rp
        JOIN public.collection_points cp ON cp.id = rp.point_id
        WHERE rp.route_id = r.id
      ),
      '[]'::jsonb
    ) AS points
  FROM public.routes r
  LEFT JOIN public.local_areas la ON la.id = COALESCE(r.local_area_id, p_local_area_id)
  WHERE r.status IN ('publicada', 'en_curso', 'finalizada')
    AND r.route_type IN ('ordinaria', 'dinamica')
    AND (
      r.local_area_id = p_local_area_id
      OR EXISTS (
        SELECT 1
        FROM public.route_points rp2
        JOIN public.collection_points cp2 ON cp2.id = rp2.point_id
        WHERE rp2.route_id = r.id
          AND cp2.local_area_id = p_local_area_id
      )
    )
  ORDER BY
    CASE r.status
      WHEN 'en_curso' THEN 0
      WHEN 'publicada' THEN 1
      ELSE 2
    END ASC,
    r.route_date DESC,
    r.created_at DESC;
$function$;

GRANT EXECUTE ON FUNCTION public.get_active_routes_by_neighborhood(uuid) TO anon, authenticated, service_role;

-- Consulta ligera para refrescar estado y posición GPS del camión tras eventos Realtime
CREATE OR REPLACE FUNCTION public.get_route_live_position(
  p_route_id uuid
)
RETURNS TABLE(
  route_id uuid,
  status text,
  current_lat double precision,
  current_lng double precision,
  last_location_at timestamptz
)
LANGUAGE sql
STABLE
SECURITY INVOKER
SET search_path TO 'public'
AS $function$
  SELECT
    r.id AS route_id,
    r.status,
    CASE WHEN r.current_location IS NOT NULL THEN ST_Y(r.current_location::geometry) ELSE NULL END AS current_lat,
    CASE WHEN r.current_location IS NOT NULL THEN ST_X(r.current_location::geometry) ELSE NULL END AS current_lng,
    r.last_location_at
  FROM public.routes r
  WHERE r.id = p_route_id
    AND r.status IN ('publicada', 'en_curso', 'finalizada');
$function$;

GRANT EXECUTE ON FUNCTION public.get_route_live_position(uuid) TO anon, authenticated, service_role;

-- Crea o actualiza la suscripción de radar del ciudadano y sincroniza su perfil
CREATE OR REPLACE FUNCTION public.upsert_radar_subscription(
  p_local_area_id uuid,
  p_radius_meters integer,
  p_is_active boolean,
  p_lat double precision DEFAULT NULL,
  p_lng double precision DEFAULT NULL
)
RETURNS json
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path TO 'public'
AS $function$
DECLARE
  v_user_id uuid := (select auth.uid());
  v_area_name text;
  v_center geography;
  v_existing_center geography;
  v_sub_id uuid;
BEGIN
  IF v_user_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión para configurar el radar de proximidad.';
  END IF;

  IF p_radius_meters IS NULL OR p_radius_meters < 100 OR p_radius_meters > 1000 THEN
    RAISE EXCEPTION 'El radio del radar debe estar entre 100 y 1000 metros.';
  END IF;

  SELECT la.name INTO v_area_name
  FROM public.local_areas la
  WHERE la.id = p_local_area_id AND la.is_active = true;

  IF v_area_name IS NULL THEN
    RAISE EXCEPTION 'El barrio seleccionado no existe o no está activo.';
  END IF;

  -- Resuelve el centro de la geocerca usando GPS explícito, suscripción previa, hogar o primer punto del barrio
  IF p_lat IS NOT NULL AND p_lng IS NOT NULL THEN
    v_center := ST_SetSRID(ST_MakePoint(p_lng, p_lat), 4326)::geography;
  ELSE
    SELECT rs.center_location INTO v_existing_center
    FROM public.radar_subscriptions rs
    WHERE rs.citizen_id = v_user_id AND rs.local_area_id = p_local_area_id
    LIMIT 1;

    IF v_existing_center IS NOT NULL THEN
      v_center := v_existing_center;
    ELSE
      SELECT c.home_location INTO v_existing_center
      FROM public.citizens c
      WHERE c.profile_id = v_user_id;

      IF v_existing_center IS NOT NULL THEN
        v_center := v_existing_center;
      ELSE
        SELECT cp.location INTO v_existing_center
        FROM public.collection_points cp
        WHERE cp.local_area_id = p_local_area_id
        ORDER BY cp.created_at ASC
        LIMIT 1;

        v_center := COALESCE(
          v_existing_center,
          ST_SetSRID(ST_MakePoint(-76.1953, 4.0847), 4326)::geography
        );
      END IF;
    END IF;
  END IF;

  INSERT INTO public.radar_subscriptions (
    citizen_id,
    local_area_id,
    name,
    center_location,
    radius_meters,
    is_active
  )
  VALUES (
    v_user_id,
    p_local_area_id,
    v_area_name,
    v_center,
    p_radius_meters,
    COALESCE(p_is_active, true)
  )
  ON CONFLICT (citizen_id, local_area_id) WHERE local_area_id IS NOT NULL
  DO UPDATE SET
    name = EXCLUDED.name,
    center_location = EXCLUDED.center_location,
    radius_meters = EXCLUDED.radius_meters,
    is_active = EXCLUDED.is_active,
    updated_at = now()
  RETURNING id INTO v_sub_id;

  -- Sincroniza el radio preferido y la ubicación de referencia del perfil ciudadano
  UPDATE public.citizens
  SET
    notification_radius_meters = p_radius_meters,
    home_location = CASE
      WHEN p_lat IS NOT NULL AND p_lng IS NOT NULL THEN v_center
      ELSE home_location
    END,
    updated_at = now()
  WHERE profile_id = v_user_id;

  RETURN json_build_object(
    'id', v_sub_id,
    'local_area_id', p_local_area_id,
    'neighborhood_name', v_area_name,
    'radius_meters', p_radius_meters,
    'is_active', COALESCE(p_is_active, true),
    'lat', ST_Y(v_center::geometry),
    'lng', ST_X(v_center::geometry)
  );
END;
$function$;

GRANT EXECUTE ON FUNCTION public.upsert_radar_subscription(uuid, integer, boolean, double precision, double precision) TO authenticated, service_role;

-- Obtiene la suscripción de radar del ciudadano para un barrio o el radio por defecto de su perfil
CREATE OR REPLACE FUNCTION public.get_my_radar_subscription(
  p_local_area_id uuid
)
RETURNS TABLE(
  local_area_id uuid,
  neighborhood_name text,
  radius_meters integer,
  is_active boolean,
  lat double precision,
  lng double precision
)
LANGUAGE plpgsql
STABLE
SECURITY INVOKER
SET search_path TO 'public'
AS $function$
DECLARE
  v_user_id uuid := (select auth.uid());
BEGIN
  IF v_user_id IS NULL THEN
    RETURN;
  END IF;

  RETURN QUERY
  SELECT
    rs.local_area_id,
    rs.name AS neighborhood_name,
    rs.radius_meters,
    rs.is_active,
    ST_Y(rs.center_location::geometry) AS lat,
    ST_X(rs.center_location::geometry) AS lng
  FROM public.radar_subscriptions rs
  WHERE rs.citizen_id = v_user_id
    AND rs.local_area_id = p_local_area_id
  LIMIT 1;

  IF NOT FOUND THEN
    RETURN QUERY
    SELECT
      la.id AS local_area_id,
      la.name AS neighborhood_name,
      COALESCE(c.notification_radius_meters, 500) AS radius_meters,
      true AS is_active,
      CASE WHEN c.home_location IS NOT NULL THEN ST_Y(c.home_location::geometry) ELSE NULL END AS lat,
      CASE WHEN c.home_location IS NOT NULL THEN ST_X(c.home_location::geometry) ELSE NULL END AS lng
    FROM public.local_areas la
    LEFT JOIN public.citizens c ON c.profile_id = v_user_id
    WHERE la.id = p_local_area_id
    LIMIT 1;
  END IF;
END;
$function$;

GRANT EXECUTE ON FUNCTION public.get_my_radar_subscription(uuid) TO authenticated, service_role;

-- Inicia una ruta activa desde el perfil chofer y evalúa alertas de proximidad para la nueva pasada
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
  v_neighborhood_name text;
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

  SELECT la.name INTO v_neighborhood_name
  FROM public.local_areas la
  WHERE la.id = v_route.local_area_id;

  -- Evalúa ciudadanos dentro de su radio configurado y emite una única alerta por pasada
  WITH matched AS (
    SELECT
      rs.citizen_id,
      rs.name AS sub_area_name,
      rs.radius_meters,
      ROUND(ST_Distance(rs.center_location, v_truck_point))::integer AS distance_meters
    FROM public.radar_subscriptions rs
    WHERE rs.is_active = true
      AND ST_DWithin(rs.center_location, v_truck_point, rs.radius_meters)
  ),
  inserted_alerts AS (
    INSERT INTO public.route_proximity_alerts_sent (route_id, pass_id, citizen_id, distance_meters)
    SELECT p_route_id, v_pass_id, m.citizen_id, m.distance_meters
    FROM matched m
    ON CONFLICT (route_id, pass_id, citizen_id) DO NOTHING
    RETURNING citizen_id, distance_meters
  ),
  inserted_notifications AS (
    INSERT INTO public.notifications (profile_id, title, body, type, data)
    SELECT
      ia.citizen_id,
      'El camión recolector está cerca',
      'El camión se encuentra a ' || ia.distance_meters || ' m de tu punto en ' || COALESCE(v_neighborhood_name, m.sub_area_name, 'tu barrio') || '. Prepara tus residuos.',
      'proximidad',
      jsonb_build_object(
        'route_id', p_route_id,
        'local_area_id', v_route.local_area_id,
        'distance_meters', ia.distance_meters,
        'pass_id', v_pass_id
      )
    FROM inserted_alerts ia
    JOIN matched m ON m.citizen_id = ia.citizen_id
    RETURNING id
  )
  SELECT count(*) INTO v_alerts_count FROM inserted_notifications;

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

-- Actualiza la ubicación GPS del camión en curso y notifica a ciudadanos que ingresan a su geocerca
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
  v_alerts_count integer := 0;
  v_neighborhood_name text;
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

  UPDATE public.routes
  SET
    active_pass_id = v_pass_id,
    current_location = v_truck_point,
    last_location_at = now(),
    updated_at = now()
  WHERE id = p_route_id;

  SELECT la.name INTO v_neighborhood_name
  FROM public.local_areas la
  WHERE la.id = v_route.local_area_id;

  WITH matched AS (
    SELECT
      rs.citizen_id,
      rs.name AS sub_area_name,
      rs.radius_meters,
      ROUND(ST_Distance(rs.center_location, v_truck_point))::integer AS distance_meters
    FROM public.radar_subscriptions rs
    WHERE rs.is_active = true
      AND ST_DWithin(rs.center_location, v_truck_point, rs.radius_meters)
  ),
  inserted_alerts AS (
    INSERT INTO public.route_proximity_alerts_sent (route_id, pass_id, citizen_id, distance_meters)
    SELECT p_route_id, v_pass_id, m.citizen_id, m.distance_meters
    FROM matched m
    ON CONFLICT (route_id, pass_id, citizen_id) DO NOTHING
    RETURNING citizen_id, distance_meters
  ),
  inserted_notifications AS (
    INSERT INTO public.notifications (profile_id, title, body, type, data)
    SELECT
      ia.citizen_id,
      'El camión recolector está cerca',
      'El camión se encuentra a ' || ia.distance_meters || ' m de tu punto en ' || COALESCE(v_neighborhood_name, m.sub_area_name, 'tu barrio') || '. Prepara tus residuos.',
      'proximidad',
      jsonb_build_object(
        'route_id', p_route_id,
        'local_area_id', v_route.local_area_id,
        'distance_meters', ia.distance_meters,
        'pass_id', v_pass_id
      )
    FROM inserted_alerts ia
    JOIN matched m ON m.citizen_id = ia.citizen_id
    RETURNING id
  )
  SELECT count(*) INTO v_alerts_count FROM inserted_notifications;

  RETURN json_build_object(
    'success', true,
    'route_id', p_route_id,
    'lat', p_lat,
    'lng', p_lng,
    'alerts_triggered', v_alerts_count
  );
END;
$function$;

-- Finaliza la ruta activa del chofer y deja de compartir la ubicación del vehículo
CREATE OR REPLACE FUNCTION public.driver_finish_route(
  p_route_id uuid
)
RETURNS json
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public'
AS $function$
DECLARE
  v_actor_id uuid := (select auth.uid());
  v_route record;
BEGIN
  IF v_actor_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión como chofer para finalizar la ruta.';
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
    RAISE EXCEPTION 'No tiene permisos para finalizar esta ruta.';
  END IF;

  UPDATE public.routes
  SET
    status = 'finalizada',
    completed_at = now(),
    current_location = NULL,
    updated_at = now()
  WHERE id = p_route_id;

  RETURN json_build_object(
    'success', true,
    'route_id', p_route_id,
    'status', 'finalizada'
  );
END;
$function$;

REVOKE EXECUTE ON FUNCTION public.driver_start_route(uuid, double precision, double precision) FROM PUBLIC, anon;
REVOKE EXECUTE ON FUNCTION public.driver_update_route_location(uuid, double precision, double precision) FROM PUBLIC, anon;
REVOKE EXECUTE ON FUNCTION public.driver_finish_route(uuid) FROM PUBLIC, anon;
GRANT EXECUTE ON FUNCTION public.driver_start_route(uuid, double precision, double precision) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.driver_update_route_location(uuid, double precision, double precision) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.driver_finish_route(uuid) TO authenticated, service_role;

-- Carga inicial idempotente de rutas ordinarias y puntos GPS para barrios de Tuluá
DO $$
DECLARE
  v_company_id uuid;
  v_area_id uuid;
  v_route_id uuid;
  v_point_id uuid;
  v_seed record;
  v_pt jsonb;
  v_seq integer;
BEGIN
  -- Selecciona la empresa prestadora de aseo aprobada o la primera empresa registrada
  SELECT id INTO v_company_id
  FROM public.companies
  WHERE 'aseo' = ANY(type) AND status = 'aprobado'
  ORDER BY created_at ASC
  LIMIT 1;

  IF v_company_id IS NULL THEN
    SELECT id INTO v_company_id
    FROM public.companies
    ORDER BY created_at ASC
    LIMIT 1;
  END IF;

  IF v_company_id IS NULL THEN
    RETURN;
  END IF;

  FOR v_seed IN
    SELECT * FROM (
      VALUES
        (
          'El Centro',
          'Ruta Ordinaria Centro Histórico',
          ARRAY[1, 3, 5],
          360,
          600,
          'publicada',
          '[
            {"label": "Parque Boyacá · Cra. 26 con Cll. 27", "lat": 4.0847, "lng": -76.1953},
            {"label": "Cra. 25 con Cll. 26 · Sector Comercial", "lat": 4.0856, "lng": -76.1945},
            {"label": "Cll. 25 con Cra. 28 · Galería", "lat": 4.0869, "lng": -76.1967},
            {"label": "Cra. 27 con Cll. 29 · Alcaldía", "lat": 4.0835, "lng": -76.1962},
            {"label": "Cll. 28 con Cra. 24 · Puente Negro", "lat": 4.0841, "lng": -76.1931}
          ]'::jsonb
        ),
        (
          'La Esperanza',
          'Ruta Ordinaria La Esperanza',
          ARRAY[1, 3, 5],
          390,
          660,
          'publicada',
          '[
            {"label": "Entrada La Esperanza · Cll. 25", "lat": 4.0792, "lng": -76.2018},
            {"label": "Cra. 18 con Cll. 23 · Parque Principal", "lat": 4.0781, "lng": -76.2031},
            {"label": "Cll. 22 con Cra. 16 · Sector Escolar", "lat": 4.0769, "lng": -76.2044},
            {"label": "Cra. 15 con Cll. 24 · Cancha Múltiple", "lat": 4.0778, "lng": -76.2056},
            {"label": "Cll. 26 con Cra. 17 · Salida Sur", "lat": 4.0796, "lng": -76.2039}
          ]'::jsonb
        ),
        (
          'El Principe',
          'Ruta Ordinaria El Príncipe',
          ARRAY[2, 4, 6],
          360,
          630,
          'publicada',
          '[
            {"label": "Avenida Principal El Príncipe · Cll. 34", "lat": 4.0748, "lng": -76.1985},
            {"label": "Parque El Príncipe · Cra. 22", "lat": 4.0736, "lng": -76.1999},
            {"label": "Cll. 36 con Cra. 24 · Zona Residencial", "lat": 4.0725, "lng": -76.1978},
            {"label": "Cra. 25 con Cll. 35 · Centro Comercial", "lat": 4.0739, "lng": -76.1964},
            {"label": "Cll. 33 con Cra. 23 · Retorno", "lat": 4.0754, "lng": -76.1972}
          ]'::jsonb
        ),
        (
          'Alvernia',
          'Ruta Ordinaria Alvernia',
          ARRAY[1, 3, 5],
          420,
          690,
          'publicada',
          '[
            {"label": "Cll. 27 con Cra. 34 · Entrada Alvernia", "lat": 4.0812, "lng": -76.1904},
            {"label": "Cra. 36 con Cll. 28 · Parque Alvernia", "lat": 4.0801, "lng": -76.1889},
            {"label": "Cll. 30 con Cra. 37 · Sector Salud", "lat": 4.0789, "lng": -76.1881},
            {"label": "Cra. 35 con Cll. 31 · Esquina Sur", "lat": 4.0782, "lng": -76.1897},
            {"label": "Cll. 29 con Cra. 33 · Conexión Río", "lat": 4.0798, "lng": -76.1912}
          ]'::jsonb
        ),
        (
          'Victoria',
          'Ruta Ordinaria Victoria',
          ARRAY[2, 4, 6],
          390,
          660,
          'publicada',
          '[
            {"label": "Cll. 25 con Cra. 30 · Inicio Victoria", "lat": 4.0862, "lng": -76.1914},
            {"label": "Cra. 32 con Cll. 24 · Parque Victoria", "lat": 4.0873, "lng": -76.1898},
            {"label": "Cll. 22 con Cra. 33 · Zona Residencial", "lat": 4.0884, "lng": -76.1887},
            {"label": "Cra. 31 con Cll. 21 · Sector Colegio", "lat": 4.0891, "lng": -76.1905},
            {"label": "Cll. 23 con Cra. 29 · Retorno", "lat": 4.0876, "lng": -76.1919}
          ]'::jsonb
        ),
        (
          'Salesiano',
          'Ruta Ordinaria Salesiano',
          ARRAY[1, 3, 5],
          450,
          720,
          'publicada',
          '[
            {"label": "Cll. 26 con Cra. 21 · Colegio Salesiano", "lat": 4.0889, "lng": -76.1972},
            {"label": "Cra. 20 con Cll. 24 · Parque Salesiano", "lat": 4.0902, "lng": -76.1981},
            {"label": "Cll. 22 con Cra. 22 · Zona Deportiva", "lat": 4.0914, "lng": -76.1965},
            {"label": "Cra. 23 con Cll. 23 · Sector Norte", "lat": 4.0906, "lng": -76.1952},
            {"label": "Cll. 25 con Cra. 22 · Cierre Salesiano", "lat": 4.0893, "lng": -76.1961}
          ]'::jsonb
        ),
        (
          'Sajonia',
          'Ruta Ordinaria Sajonia',
          ARRAY[2, 4, 6],
          420,
          690,
          'publicada',
          '[
            {"label": "Cra. 28 con Cll. 19 · Entrada Sajonia", "lat": 4.0918, "lng": -76.1932},
            {"label": "Cll. 18 con Cra. 30 · Parque Sajonia", "lat": 4.0931, "lng": -76.1918},
            {"label": "Cra. 31 con Cll. 16 · Sector Residencial", "lat": 4.0943, "lng": -76.1909},
            {"label": "Cll. 17 con Cra. 29 · Zona Comercial", "lat": 4.0936, "lng": -76.1927},
            {"label": "Cra. 27 con Cll. 18 · Salida", "lat": 4.0924, "lng": -76.1941}
          ]'::jsonb
        ),
        (
          'Ruben Cruz Velez',
          'Ruta Ordinaria Rubén Cruz Vélez',
          ARRAY[1, 3, 5],
          840,
          1080,
          'publicada',
          '[
            {"label": "Entrada Rubén Cruz · Transversal 12", "lat": 4.0715, "lng": -76.1856},
            {"label": "Parque Central Rubén Cruz Vélez", "lat": 4.0704, "lng": -76.1842},
            {"label": "Sector Polideportivo · Cll. 38", "lat": 4.0692, "lng": -76.1831},
            {"label": "Zona Comercial Sur · Cra. 39", "lat": 4.0686, "lng": -76.1850},
            {"label": "Salida Transversal · Retorno", "lat": 4.0701, "lng": -76.1864}
          ]'::jsonb
        ),
        (
          'Farfan',
          'Ruta Ordinaria Farfán',
          ARRAY[2, 4, 6],
          840,
          1080,
          'publicada',
          '[
            {"label": "Avenida Cali · Entrada Farfán", "lat": 4.0958, "lng": -76.2015},
            {"label": "Parque Farfán · Zona Central", "lat": 4.0972, "lng": -76.2028},
            {"label": "Sector Institución Educativa Farfán", "lat": 4.0985, "lng": -76.2011},
            {"label": "Cancha Comunitaria Farfán", "lat": 4.0979, "lng": -76.1995},
            {"label": "Salida Avenida Principal Farfán", "lat": 4.0964, "lng": -76.2001}
          ]'::jsonb
        ),
        (
          'Tomas Uribe Uribe',
          'Ruta Ordinaria Tomás Uribe Uribe',
          ARRAY[1, 3, 5],
          360,
          600,
          'publicada',
          '[
            {"label": "Hospital Tomás Uribe · Cll. 27", "lat": 4.0828, "lng": -76.1868},
            {"label": "Cra. 40 con Cll. 26 · Sector Salud", "lat": 4.0841, "lng": -76.1855},
            {"label": "Cll. 25 con Cra. 41 · Parque", "lat": 4.0853, "lng": -76.1846},
            {"label": "Cra. 39 con Cll. 24 · Zona Residencial", "lat": 4.0858, "lng": -76.1863},
            {"label": "Cll. 26 con Cra. 38 · Cierre", "lat": 4.0839, "lng": -76.1874}
          ]'::jsonb
        ),
        (
          'Prados del Norte',
          'Ruta Ordinaria Prados del Norte',
          ARRAY[2, 4, 6],
          390,
          660,
          'publicada',
          '[
            {"label": "Entrada Prados del Norte · Cll. 14", "lat": 4.0962, "lng": -76.1948},
            {"label": "Parque Prados del Norte", "lat": 4.0975, "lng": -76.1934},
            {"label": "Sector Manzana C · Zona Norte", "lat": 4.0988, "lng": -76.1922},
            {"label": "Esquina Polideportivo Norte", "lat": 4.0981, "lng": -76.1943},
            {"label": "Retorno Avenida Norte", "lat": 4.0969, "lng": -76.1955}
          ]'::jsonb
        ),
        (
          'Ciudad Campestre',
          'Ruta Ordinaria Ciudad Campestre',
          ARRAY[1, 3, 5],
          420,
          660,
          'publicada',
          '[
            {"label": "Portería Ciudad Campestre", "lat": 4.0678, "lng": -76.1912},
            {"label": "Glorieta Interior Campestre", "lat": 4.0665, "lng": -76.1901},
            {"label": "Parque Ecológico Campestre", "lat": 4.0654, "lng": -76.1916},
            {"label": "Sector Etapa II · Sur", "lat": 4.0662, "lng": -76.1930},
            {"label": "Salida Principal Ciudad Campestre", "lat": 4.0674, "lng": -76.1924}
          ]'::jsonb
        )
    ) AS t(area_name, r_name, s_days, s_min, e_min, r_status, pts)
  LOOP
    SELECT id INTO v_area_id
    FROM public.local_areas
    WHERE area_type = 'neighborhood'
      AND is_active = true
      AND lower(btrim(name)) = lower(btrim(v_seed.area_name))
    LIMIT 1;

    IF v_area_id IS NULL THEN
      CONTINUE;
    END IF;

    IF EXISTS (
      SELECT 1
      FROM public.routes
      WHERE local_area_id = v_area_id
        AND route_type = 'ordinaria'
    ) THEN
      CONTINUE;
    END IF;

    INSERT INTO public.routes (
      company_id,
      created_by,
      route_date,
      status,
      route_type,
      local_area_id,
      route_name,
      service_days,
      start_minute,
      end_minute,
      published_at
    )
    VALUES (
      v_company_id,
      NULL,
      CURRENT_DATE,
      v_seed.r_status,
      'ordinaria',
      v_area_id,
      v_seed.r_name,
      v_seed.s_days,
      v_seed.s_min,
      v_seed.e_min,
      now()
    )
    RETURNING id INTO v_route_id;

    v_seq := 1;
    FOR v_pt IN SELECT * FROM jsonb_array_elements(v_seed.pts)
    LOOP
      INSERT INTO public.collection_points (label, location, neighborhood, local_area_id)
      VALUES (
        v_pt->>'label',
        ST_SetSRID(ST_MakePoint((v_pt->>'lng')::double precision, (v_pt->>'lat')::double precision), 4326)::geography,
        v_seed.area_name,
        v_area_id
      )
      RETURNING id INTO v_point_id;

      INSERT INTO public.route_points (route_id, point_id, sequence_order, priority_score, visited)
      VALUES (v_route_id, v_point_id, v_seq, 1.0, false);

      v_seq := v_seq + 1;
    END LOOP;
  END LOOP;
END $$;
