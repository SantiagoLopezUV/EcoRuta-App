-- Permite a operadores autorizados, dueños de empresa y administradores EcoRuta aprobar o rechazar recicladores
-- Endpoints RPC de aprobación manual y consulta de solicitudes pendientes de recicladores

CREATE OR REPLACE FUNCTION public.review_recycler_application(
  p_recycler_profile_id uuid,
  p_decision text,
  p_rejection_reason text DEFAULT NULL
)
RETURNS json
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
DECLARE
  v_actor_id uuid := auth.uid();
  v_decision text := lower(NULLIF(TRIM(p_decision), ''));
  v_reason text := NULLIF(TRIM(p_rejection_reason), '');
  v_recycler record;
  v_is_authorized boolean := false;
  v_company_name text;
BEGIN
  IF v_actor_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión para revisar solicitudes de recicladores.';
  END IF;

  IF v_decision IS NULL OR v_decision NOT IN ('aprobado', 'rechazado') THEN
    RAISE EXCEPTION 'Decisión inválida: debe ser aprobado o rechazado.';
  END IF;

  IF v_decision = 'rechazado' AND v_reason IS NULL THEN
    RAISE EXCEPTION 'Debe indicar el motivo del rechazo.';
  END IF;

  SELECT *
    INTO v_recycler
  FROM public.recyclers
  WHERE profile_id = p_recycler_profile_id
  FOR UPDATE;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'La solicitud de reciclador no existe.';
  END IF;

  -- Verifica permisos: admin global, dueño/operador de la empresa vinculada o despachador autorizado para independientes
  IF public.is_admin(v_actor_id) THEN
    v_is_authorized := true;
  ELSIF v_recycler.company_id IS NOT NULL THEN
    v_is_authorized := public.is_company_owner(v_recycler.company_id, v_actor_id)
      OR public.is_company_operator(v_recycler.company_id, v_actor_id);
  ELSE
    SELECT EXISTS (
      SELECT 1
      FROM public.operators o
      WHERE o.profile_id = v_actor_id
        AND o.operator_type IN ('administrador_empresa', 'despachador')
    ) INTO v_is_authorized;
  END IF;

  IF NOT v_is_authorized THEN
    RAISE EXCEPTION 'No tiene permisos para aprobar o rechazar esta solicitud de reciclador.';
  END IF;

  IF v_recycler.company_id IS NOT NULL THEN
    SELECT c.name INTO v_company_name
    FROM public.companies c
    WHERE c.id = v_recycler.company_id;
  END IF;

  UPDATE public.recyclers
  SET
    status = v_decision,
    rejection_reason = CASE WHEN v_decision = 'rechazado' THEN v_reason ELSE NULL END,
    reviewed_by = v_actor_id,
    reviewed_at = now()
  WHERE profile_id = p_recycler_profile_id;

  IF v_decision = 'aprobado' THEN
    INSERT INTO public.user_roles (profile_id, role_code)
    VALUES (p_recycler_profile_id, 'recycler')
    ON CONFLICT (profile_id, role_code) DO NOTHING;

    -- Activa el rol reciclador solo si el usuario no tenía un perfil ciudadano previo
    UPDATE public.profiles p
    SET
      role_code = CASE
        WHEN EXISTS (SELECT 1 FROM public.citizens c WHERE c.profile_id = p.id) THEN p.role_code
        ELSE 'recycler'
      END,
      active_role = CASE
        WHEN EXISTS (SELECT 1 FROM public.citizens c WHERE c.profile_id = p.id) THEN p.active_role
        ELSE 'recycler'
      END
    WHERE p.id = p_recycler_profile_id;
  ELSE
    INSERT INTO public.notifications (profile_id, title, body, type, data)
    VALUES (
      p_recycler_profile_id,
      'Solicitud de reciclador no aprobada',
      'Tu solicitud como reciclador no fue aprobada. Motivo: ' || v_reason,
      'sistema',
      jsonb_build_object(
        'recycler_profile_id', p_recycler_profile_id,
        'company_id', v_recycler.company_id,
        'status', 'rechazado',
        'rejection_reason', v_reason
      )
    );
  END IF;

  RETURN json_build_object(
    'success', true,
    'profile_id', p_recycler_profile_id,
    'status', v_decision,
    'company_id', v_recycler.company_id,
    'company_name', v_company_name,
    'reviewed_by', v_actor_id,
    'reviewed_at', now(),
    'rejection_reason', CASE WHEN v_decision = 'rechazado' THEN v_reason ELSE NULL END
  );
END;
$function$;

-- Lista las solicitudes de recicladores pendientes visibles según el rol y empresa del revisor
CREATE OR REPLACE FUNCTION public.list_pending_recycler_applications()
RETURNS TABLE(
  profile_id uuid,
  full_name text,
  email text,
  document_id text,
  phone text,
  association_name text,
  company_id uuid,
  company_name text,
  id_document_pdf_url text,
  status text,
  created_at timestamptz
)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
DECLARE
  v_actor_id uuid := auth.uid();
  v_is_admin boolean;
  v_is_dispatcher boolean;
BEGIN
  IF v_actor_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión para consultar solicitudes pendientes.';
  END IF;

  v_is_admin := public.is_admin(v_actor_id);
  SELECT EXISTS (
    SELECT 1
    FROM public.operators o
    WHERE o.profile_id = v_actor_id
      AND o.operator_type IN ('administrador_empresa', 'despachador')
  ) INTO v_is_dispatcher;

  IF NOT (
    v_is_admin
    OR v_is_dispatcher
    OR EXISTS (SELECT 1 FROM public.companies c WHERE c.owner_profile_id = v_actor_id)
  ) THEN
    RAISE EXCEPTION 'No tiene permisos para consultar solicitudes de recicladores.';
  END IF;

  RETURN QUERY
  SELECT
    r.profile_id,
    p.full_name,
    p.email,
    p.document_id,
    COALESCE(r.phone, p.phone) AS phone,
    r.association_name,
    r.company_id,
    c.name AS company_name,
    r.id_document_pdf_url,
    r.status,
    r.created_at
  FROM public.recyclers r
  JOIN public.profiles p ON p.id = r.profile_id
  LEFT JOIN public.companies c ON c.id = r.company_id
  WHERE r.status = 'pendiente'
    AND (
      v_is_admin
      OR (r.company_id IS NOT NULL AND (public.is_company_owner(r.company_id, v_actor_id) OR public.is_company_operator(r.company_id, v_actor_id)))
      OR (r.company_id IS NULL AND v_is_dispatcher)
    )
  ORDER BY r.created_at ASC;
END;
$function$;

GRANT EXECUTE ON FUNCTION public.review_recycler_application(uuid, text, text) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.list_pending_recycler_applications() TO authenticated, service_role;
