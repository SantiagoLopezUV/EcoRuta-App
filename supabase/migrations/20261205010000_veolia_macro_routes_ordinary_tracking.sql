-- Modela cobertura muchos-a-muchos entre macro-rutas y barrios sin paradas artificiales,
-- Macro-rutas oficiales de recolección ordinaria de residuos sólidos (Veolia Tuluá)
-- soporta horarios nocturnos que cruzan medianoche y guarda el barrio preferido del ciudadano

-- Permitir franjas horarias nocturnas que cruzan medianoche
ALTER TABLE public.routes
  DROP CONSTRAINT IF EXISTS routes_end_minute_check;

ALTER TABLE public.routes
  ADD CONSTRAINT routes_end_minute_check
  CHECK (end_minute BETWEEN 0 AND 1439 AND end_minute <> start_minute);

-- Código oficial de macro-ruta y descripción de sectores cubiertos
ALTER TABLE public.routes
  ADD COLUMN IF NOT EXISTS route_code text,
  ADD COLUMN IF NOT EXISTS coverage_description text;

CREATE UNIQUE INDEX IF NOT EXISTS uq_routes_route_code
  ON public.routes (route_code)
  WHERE route_code IS NOT NULL;

-- Relación muchos-a-muchos entre macro-rutas de recolección y barrios del catálogo local_areas
CREATE TABLE IF NOT EXISTS public.route_local_areas (
  route_id uuid NOT NULL REFERENCES public.routes(id) ON DELETE CASCADE,
  local_area_id uuid NOT NULL REFERENCES public.local_areas(id) ON DELETE CASCADE,
  created_at timestamptz DEFAULT now() NOT NULL,
  PRIMARY KEY (route_id, local_area_id)
);

CREATE INDEX IF NOT EXISTS idx_route_local_areas_local_area_id
  ON public.route_local_areas USING btree (local_area_id);

CREATE INDEX IF NOT EXISTS idx_route_local_areas_route_id
  ON public.route_local_areas USING btree (route_id);

ALTER TABLE public.route_local_areas ENABLE ROW LEVEL SECURITY;

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1 FROM pg_policies
    WHERE schemaname = 'public'
      AND tablename = 'route_local_areas'
      AND policyname = 'Lectura publica de barrios por macro ruta'
  ) THEN
    CREATE POLICY "Lectura publica de barrios por macro ruta"
      ON public.route_local_areas
      FOR SELECT
      TO anon, authenticated
      USING (true);
  END IF;
END $$;

GRANT SELECT ON TABLE public.route_local_areas TO anon, authenticated;
GRANT ALL ON TABLE public.route_local_areas TO service_role;

-- Actualizar la consulta de rutas activas por barrio usando la cobertura de macro-rutas
-- Las rutas ordinarias de basura no retornan paradas numeradas; el seguimiento se hace por GPS en vivo del camión
DROP FUNCTION IF EXISTS public.get_active_routes_by_neighborhood(uuid);

CREATE OR REPLACE FUNCTION public.get_active_routes_by_neighborhood(
  p_local_area_id uuid
)
RETURNS TABLE(
  route_id uuid,
  route_code text,
  route_name text,
  coverage_description text,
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
    r.route_code,
    COALESCE(NULLIF(btrim(r.route_name), ''), COALESCE(r.route_code, 'Ruta ordinaria · ' || COALESCE(la.name, 'Tuluá'))) AS route_name,
    r.coverage_description,
    r.route_type,
    r.status,
    r.route_date,
    p_local_area_id AS local_area_id,
    COALESCE(la.name, '') AS neighborhood_name,
    r.service_days,
    r.start_minute,
    r.end_minute,
    CASE WHEN r.current_location IS NOT NULL THEN ST_Y(r.current_location::geometry) ELSE NULL END AS current_lat,
    CASE WHEN r.current_location IS NOT NULL THEN ST_X(r.current_location::geometry) ELSE NULL END AS current_lng,
    r.last_location_at,
    CASE
      WHEN r.route_type = 'ordinaria' THEN '[]'::jsonb
      ELSE COALESCE(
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
      )
    END AS points
  FROM public.routes r
  LEFT JOIN public.local_areas la ON la.id = p_local_area_id
  WHERE r.status IN ('publicada', 'en_curso', 'finalizada')
    AND r.route_type IN ('ordinaria', 'dinamica')
    AND (
      EXISTS (
        SELECT 1
        FROM public.route_local_areas rla
        WHERE rla.route_id = r.id
          AND rla.local_area_id = p_local_area_id
      )
      OR r.local_area_id = p_local_area_id
    )
  ORDER BY
    CASE r.status
      WHEN 'en_curso' THEN 0
      WHEN 'publicada' THEN 1
      ELSE 2
    END ASC,
    CASE
      WHEN EXTRACT(ISODOW FROM (now() AT TIME ZONE 'America/Bogota'))::integer = ANY(r.service_days) THEN 0
      ELSE 1
    END ASC,
    cardinality(r.service_days) DESC,
    r.route_date DESC,
    r.created_at DESC;
$function$;

GRANT EXECUTE ON FUNCTION public.get_active_routes_by_neighborhood(uuid) TO anon, authenticated, service_role;

-- Consulta el barrio preferido del ciudadano autenticado para evitar selección repetitiva en el mapa
CREATE OR REPLACE FUNCTION public.get_my_preferred_neighborhood()
RETURNS TABLE(
  local_area_id uuid,
  neighborhood_name text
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
    la.id AS local_area_id,
    la.name AS neighborhood_name
  FROM public.citizens c
  JOIN public.local_areas la ON la.id = c.local_area_id
  WHERE c.profile_id = v_user_id
    AND la.is_active = true
  LIMIT 1;

  IF NOT FOUND THEN
    RETURN QUERY
    SELECT
      la.id AS local_area_id,
      la.name AS neighborhood_name
    FROM public.radar_subscriptions rs
    JOIN public.local_areas la ON la.id = rs.local_area_id
    WHERE rs.citizen_id = v_user_id
      AND la.is_active = true
    ORDER BY rs.updated_at DESC
    LIMIT 1;
  END IF;
END;
$function$;

-- Persiste el barrio preferido en el perfil ciudadano al seleccionarlo por primera vez o al cambiarlo
CREATE OR REPLACE FUNCTION public.set_my_preferred_neighborhood(
  p_local_area_id uuid
)
RETURNS json
LANGUAGE plpgsql
SECURITY INVOKER
SET search_path TO 'public'
AS $function$
DECLARE
  v_user_id uuid := (select auth.uid());
  v_area_name text;
BEGIN
  IF v_user_id IS NULL THEN
    RETURN json_build_object('saved', false);
  END IF;

  SELECT la.name INTO v_area_name
  FROM public.local_areas la
  WHERE la.id = p_local_area_id
    AND la.is_active = true;

  IF v_area_name IS NULL THEN
    RAISE EXCEPTION 'El barrio seleccionado no existe o no está activo.';
  END IF;

  UPDATE public.citizens
  SET
    local_area_id = p_local_area_id,
    neighborhood = v_area_name,
    updated_at = now()
  WHERE profile_id = v_user_id;

  RETURN json_build_object(
    'saved', true,
    'local_area_id', p_local_area_id,
    'neighborhood_name', v_area_name
  );
END;
$function$;

GRANT EXECUTE ON FUNCTION public.get_my_preferred_neighborhood() TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.set_my_preferred_neighborhood(uuid) TO authenticated, service_role;

-- Retira las rutas ordinarias demostrativas previas sin código oficial y sus puntos no referenciados por reportes
DO $$
DECLARE
  v_old_route_ids uuid[];
  v_old_point_ids uuid[];
BEGIN
  SELECT array_agg(id) INTO v_old_route_ids
  FROM public.routes
  WHERE route_type = 'ordinaria'
    AND route_code IS NULL;

  IF v_old_route_ids IS NOT NULL THEN
    SELECT array_agg(DISTINCT point_id) INTO v_old_point_ids
    FROM public.route_points
    WHERE route_id = ANY(v_old_route_ids);

    DELETE FROM public.routes
    WHERE id = ANY(v_old_route_ids);

    IF v_old_point_ids IS NOT NULL THEN
      DELETE FROM public.collection_points cp
      WHERE cp.id = ANY(v_old_point_ids)
        AND NOT EXISTS (SELECT 1 FROM public.reports r WHERE r.point_id = cp.id)
        AND NOT EXISTS (SELECT 1 FROM public.route_points rp WHERE rp.point_id = cp.id);
    END IF;
  END IF;
END $$;

-- Carga oficial idempotente de las macro-rutas de recolección de residuos sólidos en Tuluá (Veolia)
DO $$
DECLARE
  v_company_id uuid;
  v_route_id uuid;
  v_area_id uuid;
  v_macro record;
  v_area_name text;
BEGIN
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

  FOR v_macro IN
    SELECT * FROM (
      VALUES
        (
          'MAC1-AGUACLARA',
          'MAC1 Aguaclara',
          'Corregimiento de Aguaclara con todos los callejones, Urb. La Holandesa, Urb. María Clara.',
          ARRAY[1, 3, 5], 360, 960,
          ARRAY[]::text[]
        ),
        (
          'MAC1-PASAJES-1',
          'MAC1 Pasajes 1',
          'Reversas de Samán del Norte, Casa Huertas, callejones de Aguaclara, El Cóndor, El Dorado, La Colina parte alta de La Rivera, Urb. Loma y Lomitas.',
          ARRAY[1, 3, 5], 360, 960,
          ARRAY['Saman del Norte', 'Casa Huertas', 'El Condor I y II', 'El Dorado']
        ),
        (
          'MAC1-LA-PAZ',
          'MAC1 La Paz',
          'El Paraíso, La Paz, San Francisco, Nueva Aguaclara, El Maná, Aguaviva, Transversal 12 de la Cra. 28 al puente Río Morales.',
          ARRAY[1, 3, 5], 360, 960,
          ARRAY[]::text[]
        ),
        (
          'MAC1-BOSQUES',
          'MAC1 Bosques',
          'Centro calles 25, 26 y 27, Bosques de Maracaibo, parte del Tercer Milenio (Cll. 5 a 2 entre Cra. 18 y 17), punto Lago Chilicote.',
          ARRAY[1, 3, 5], 360, 960,
          ARRAY['Bosques de Maracaibo', 'Tercer Milenio']
        ),
        (
          'MAC3-SAN-LUIS',
          'MAC3 San Luis',
          'Santa Isabel hasta la Cll. 9A, Jorge Eliécer Gaitán, La Campana, Flor de la Campaña, Internacional, San Luis, Tercer Milenio y parte de La Independencia.',
          ARRAY[1, 3, 5], 960, 120,
          ARRAY['Jorge Eliecer Gaitan', 'Internacional', 'Tercer Milenio', 'La Independencia']
        ),
        (
          'MAC3-MUNICIPAL',
          'MAC3 Municipal',
          'Chiminangos, Horizonte, Bello Horizonte, Diablos Rojos, Santa Isabel, La Independencia, El Refugio, Municipal, Comfamiliar y parte de El Porvenir.',
          ARRAY[1, 3, 5], 960, 120,
          ARRAY['Chiminangos', 'Horizonte', 'Bello Horizonte', 'Diablos Rojos', 'La Independencia', 'Municipal', 'Comfamiliar', 'El Porvenir']
        ),
        (
          'MAC3-CAMPINA',
          'MAC3 Campiña',
          'Cll. 6 de la Transversal 12 a la Cra. 22, Villa Colombia, parte de Municipal, Departamental, La Quinta, Los Olmos y La Campiña.',
          ARRAY[1, 3, 5], 960, 120,
          ARRAY['Villa Colombia', 'Departamental', 'La Quinta', 'La Campiña']
        ),
        (
          'MAC3-RUBEN-CRUZ',
          'MAC3 Rubén Cruz',
          'Rojas, Rubén Cruz Vélez, Senderos de Villa Liliana, Urb. San Felipe, Urb. Villa Margarita y parte de Los Olmos.',
          ARRAY[1, 3, 5], 960, 120,
          ARRAY['Rojas', 'Ruben Cruz Velez', 'Villa Liliana']
        ),
        (
          'MAC3-PALMAR',
          'MAC3 Palmar',
          'Siete de Agosto, El Bosquecito, Alameda I y II, Juan XXIII, Portales del Río, El Palmar y Samán del Norte hacia El Palmar.',
          ARRAY[1, 3, 5], 960, 120,
          ARRAY['Siete de Agosto', 'Alameda I y II', 'Portales del Rio', 'El Palmar', 'Saman del Norte']
        ),
        (
          'MAC3-MARACAIBO',
          'MAC3 Maracaibo',
          'El Jardín, Maracaibo, Riopaila, La Graciela, La Trinidad y Juan de Lemus.',
          ARRAY[1, 3, 5], 960, 120,
          ARRAY['El Jardin', 'Maracaibo', 'La Graciela', 'La Trinidad']
        ),
        (
          'MAC5-FARFAN',
          'MAC5 Farfán',
          'Farfán, Nuevo Farfán, Villa Liliana y San Marino.',
          ARRAY[1, 3, 5], 1320, 360,
          ARRAY['Farfan', 'Villa Liliana']
        ),
        (
          'MAC5-AMERICAS',
          'MAC5 Américas',
          'El Limonar, Guayacanes, Portales de Guayacanes, Prados del Norte con pasajes, Las Américas, Villa del Sur y pasajes de José Antonio Galán.',
          ARRAY[1, 3, 5], 1320, 360,
          ARRAY['Guayacanes', 'Prados del Norte', 'Las Americas', 'Villa del Sur']
        ),
        (
          'MAC5-TOMAS-URIBE',
          'MAC5 Tomás Uribe',
          'Tomás Uribe Uribe, Escobar, Las Olas, Cll. 25 del paso a nivel a Villa del Lago y Villa del Lago.',
          ARRAY[1, 3, 5], 1320, 360,
          ARRAY['Tomas Uribe Uribe', 'Escobar', 'Villa del Lago']
        ),
        (
          'MAC8-CENTRO',
          'MAC8 Centro',
          'Cra. 30 de la Cll. 31 a la 13, cuadrante Centro de Cll. 24 a 30 entre Cra. 20 y 28, y calles 26 y 27 de Cra. 30 a 40.',
          ARRAY[1, 2, 3, 4, 5, 6], 1200, 240,
          ARRAY['El Centro']
        ),
        (
          'MAC2-PASAJES-2',
          'MAC2 Pasajes 2',
          'El Bosque, Moralito, Parque Versalles, Moreno Tafur, Progresar, parte de San Pedro Claver y barrio La Cruz.',
          ARRAY[2, 4, 6], 360, 960,
          ARRAY['El Bosque', 'Progresar', 'San Pedro Claver']
        ),
        (
          'MAC2-POPULAR',
          'MAC2 Popular',
          'Popular, parte de Villanueva (Cll. 18 a 21), Coliseo de Ferias, La Villa, Nuevo Morales, El Cóndor II, Estambul, La Santa Cruz y Palobonito.',
          ARRAY[2, 4, 6], 360, 960,
          ARRAY['Popular', 'La Villa', 'Estambul', 'La Santa Cruz', 'Palobonito']
        ),
        (
          'MAC2-12-DE-OCTUBRE',
          'MAC2 12 de Octubre',
          'El Príncipe, Nuevo Príncipe, Lusitania, Doce de Octubre, San Carlos, El Principito, Laguito, Avenida Kennedy y Coliseo Deportivo.',
          ARRAY[2, 4, 6], 360, 960,
          ARRAY['El Principe', 'Lusitania', 'Doce de Octubre']
        ),
        (
          'MAC2-SANTA-RITA',
          'MAC2 Santa Rita',
          'Santa Rita del Río I y II, Urb. Peñaranda, San Antonio, La Inmaculada y Las Brisas.',
          ARRAY[2, 4, 6], 360, 960,
          ARRAY['Santa Rita del Río', 'San Antonio', 'La Inmaculada', 'Las Brisas']
        ),
        (
          'MAC4-SALESIANOS',
          'MAC4 Salesianos',
          'Salesiano, La Merced, Sajonia, Pueblo Nuevo, Las Acacias y El Lago.',
          ARRAY[2, 4, 6], 960, 120,
          ARRAY['Salesiano', 'Sajonia', 'Pueblo Nuevo', 'El Lago']
        ),
        (
          'MAC4-AV-CALI',
          'MAC4 Av. Cali',
          'Callejón La Bastilla, Olímpico, Quintas de San Felipe, La Bastilla, Urb. Lusitania, Avenida Cali, Las Veraneras y sector Salesianos.',
          ARRAY[2, 4, 6], 960, 120,
          ARRAY['La Bastilla', 'Avenida Cali', 'Las Veraneras']
        ),
        (
          'MAC4-ALVERNIA',
          'MAC4 Alvernia',
          'Alvernia, Nuevo Alvernia, Céspedes, Villanueva, Entre Ríos y Urb. La Rivera.',
          ARRAY[2, 4, 6], 960, 120,
          ARRAY['Alvernia', 'Cespedes', 'Villanueva', 'Entre Rios', 'La Rivera']
        ),
        (
          'MAC4-PANAMERICANO',
          'MAC4 Panamericano',
          'Panamericano, Franciscanos, Victoria, Miraflores, San Vicente y calles 26 y 27 desde Cra. 30.',
          ARRAY[2, 4, 6], 960, 120,
          ARRAY['Panamericano', 'Franciscanos', 'Victoria', 'Miraflores']
        ),
        (
          'MAC4-FATIMA',
          'MAC4 Fátima',
          'Parte de Victoria (Cll. 31 a 34 entre Cra. 30 y 40), Fátima, Nuevo Fátima, Villa del Río y Avenida Gaitán hasta la 31.',
          ARRAY[2, 4, 6], 960, 120,
          ARRAY['Fatima']
        ),
        (
          'MAC4-RETIRO',
          'MAC4 Retiro',
          'Parte de La Rivera (doble calzada hacia Ciudad Campestre), Ciudad Campestre, Villa Campestre, El Retiro, El Jazmín, San Benito y Urb. El Trébol.',
          ARRAY[2, 4, 6], 960, 120,
          ARRAY['Ciudad Campestre', 'Villa Campestre', 'El Retiro', 'El Jazmin', 'San Benito']
        ),
        (
          'MAC6-DELICIAS',
          'MAC6 Delicias',
          'Las Delicias, Corazón del Valle, Primero de Mayo, Buenos Aires, Urb. La Esperanza, El Pinar y 350 Años.',
          ARRAY[2, 4, 6], 1320, 360,
          ARRAY['Las Delicias', 'Buenos Aires', 'La Esperanza']
        ),
        (
          'MAC6-PLAYAS',
          'MAC6 Playas',
          'Las Nieves, El Descanso I y II, Laureles I y II, Asoagrín, San Pedro Claver II, Bolívar, Vía Nariño y Los Tolúes.',
          ARRAY[2, 4, 6], 1320, 360,
          ARRAY['Las Nieves', 'Laureles I y II', 'Asoagrin', 'San Pedro Claver', 'Bolivar']
        ),
        (
          'MAC6-BOLIVAR',
          'MAC6 Bolívar',
          'Marandúa, Playas, La Ceiba, parte de El Porvenir (Cll. 25 a 26), parte de Las Delicias y Bolívar.',
          ARRAY[2, 4, 6], 1320, 360,
          ARRAY['Marandua', 'La Ceiba', 'El Porvenir', 'Bolivar']
        ),
        (
          'MAC17-CENTRO-DOMINGO',
          'MAC17 Centro Domingo',
          'Sector Centro y vías principales (Cra. 40, Cra. 30, Av. Kennedy, Av. Simón Bolívar, Transversal 12, Galerías y Villa Palma).',
          ARRAY[7], 480, 1140,
          ARRAY['El Centro']
        ),
        (
          'MAC11-VEREDA-NARINO',
          'MAC11 Vereda Nariño',
          'Vereda Tres Esquinas y sus callejones, Santo Aparecido, Gato Negro, El Cairo, La Palmera, Nariño, Palo Mestizo y Parcelación El Llanito.',
          ARRAY[3, 6], 360, 960,
          ARRAY[]::text[]
        ),
        (
          'MAC10-VEREDA-LA-MARINA',
          'MAC10 Vereda La Marina',
          'La Marina, Iberia Baja, La Moralia y Vía de Tuluá a La Marina.',
          ARRAY[1, 4], 360, 960,
          ARRAY[]::text[]
        ),
        (
          'MAC12-VEREDAS-TULUA',
          'MAC12 Veredas Tuluá',
          'Callejón Caracas, Cienegueta, San Juan de la Loma, Campo Alegre, La Balastrera, Bocas de Tuluá, Vía Los Caímos y Papayal.',
          ARRAY[2, 5], 360, 960,
          ARRAY[]::text[]
        )
    ) AS t(r_code, r_name, r_coverage, s_days, s_min, e_min, area_names)
  LOOP
    INSERT INTO public.routes (
      company_id,
      created_by,
      route_date,
      status,
      route_type,
      route_code,
      route_name,
      coverage_description,
      service_days,
      start_minute,
      end_minute,
      published_at
    )
    VALUES (
      v_company_id,
      NULL,
      CURRENT_DATE,
      'publicada',
      'ordinaria',
      v_macro.r_code,
      v_macro.r_name,
      v_macro.r_coverage,
      v_macro.s_days,
      v_macro.s_min,
      v_macro.e_min,
      now()
    )
    ON CONFLICT (route_code) WHERE route_code IS NOT NULL
    DO UPDATE SET
      route_name = EXCLUDED.route_name,
      coverage_description = EXCLUDED.coverage_description,
      service_days = EXCLUDED.service_days,
      start_minute = EXCLUDED.start_minute,
      end_minute = EXCLUDED.end_minute,
      updated_at = now()
    RETURNING id INTO v_route_id;

    FOREACH v_area_name IN ARRAY v_macro.area_names
    LOOP
      SELECT id INTO v_area_id
      FROM public.local_areas
      WHERE area_type = 'neighborhood'
        AND is_active = true
        AND lower(btrim(name)) = lower(btrim(v_area_name))
      LIMIT 1;

      IF v_area_id IS NOT NULL THEN
        INSERT INTO public.route_local_areas (route_id, local_area_id)
        VALUES (v_route_id, v_area_id)
        ON CONFLICT (route_id, local_area_id) DO NOTHING;
      END IF;
    END LOOP;
  END LOOP;
END $$;
