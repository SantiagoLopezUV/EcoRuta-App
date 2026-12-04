-- Restringe la aprobación y rechazo de comercios exclusivamente al Administrador EcoRuta
-- Endpoints RPC de verificación administrativa de comercios aliados

CREATE OR REPLACE FUNCTION public.review_business_application(
  p_business_profile_id uuid,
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
  v_business record;
BEGIN
  IF v_actor_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión para verificar comercios aliados.';
  END IF;

  IF NOT public.is_admin(v_actor_id) THEN
    RAISE EXCEPTION 'Solo el Administrador EcoRuta puede aprobar o rechazar comercios aliados.';
  END IF;

  IF v_decision IS NULL OR v_decision NOT IN ('aprobado', 'rechazado') THEN
    RAISE EXCEPTION 'Decisión inválida: debe ser aprobado o rechazado.';
  END IF;

  IF v_decision = 'rechazado' AND v_reason IS NULL THEN
    RAISE EXCEPTION 'Debe indicar el motivo del rechazo del comercio.';
  END IF;

  SELECT *
    INTO v_business
  FROM public.businesses
  WHERE profile_id = p_business_profile_id
  FOR UPDATE;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'La solicitud de comercio aliado no existe.';
  END IF;

  UPDATE public.businesses
  SET
    status = v_decision,
    rejection_reason = CASE WHEN v_decision = 'rechazado' THEN v_reason ELSE NULL END,
    reviewed_by = v_actor_id,
    reviewed_at = now()
  WHERE profile_id = p_business_profile_id;

  IF v_decision = 'aprobado' THEN
    INSERT INTO public.user_roles (profile_id, role_code)
    VALUES (p_business_profile_id, 'business')
    ON CONFLICT (profile_id, role_code) DO NOTHING;

    UPDATE public.profiles p
    SET
      role_code = CASE
        WHEN EXISTS (SELECT 1 FROM public.citizens c WHERE c.profile_id = p.id) THEN p.role_code
        ELSE 'business'
      END,
      active_role = CASE
        WHEN EXISTS (SELECT 1 FROM public.citizens c WHERE c.profile_id = p.id) THEN p.active_role
        ELSE 'business'
      END
    WHERE p.id = p_business_profile_id;

    INSERT INTO public.notifications (profile_id, title, body, type, data)
    VALUES (
      p_business_profile_id,
      'Comercio aliado aprobado',
      'Tu comercio ' || v_business.business_name || ' fue aprobado en EcoRuta. Ya puedes publicar beneficios.',
      'sistema',
      jsonb_build_object(
        'business_profile_id', p_business_profile_id,
        'business_name', v_business.business_name,
        'status', 'aprobado'
      )
    );
  ELSE
    INSERT INTO public.notifications (profile_id, title, body, type, data)
    VALUES (
      p_business_profile_id,
      'Solicitud de comercio no aprobada',
      'Tu comercio ' || v_business.business_name || ' no fue aprobado. Motivo: ' || v_reason,
      'sistema',
      jsonb_build_object(
        'business_profile_id', p_business_profile_id,
        'business_name', v_business.business_name,
        'status', 'rechazado',
        'rejection_reason', v_reason
      )
    );
  END IF;

  RETURN json_build_object(
    'success', true,
    'profile_id', p_business_profile_id,
    'business_name', v_business.business_name,
    'status', v_decision,
    'reviewed_by', v_actor_id,
    'reviewed_at', now(),
    'rejection_reason', CASE WHEN v_decision = 'rechazado' THEN v_reason ELSE NULL END
  );
END;
$function$;

-- Lista los comercios aliados pendientes de verificación para el panel de administración EcoRuta
CREATE OR REPLACE FUNCTION public.list_pending_business_applications()
RETURNS TABLE(
  profile_id uuid,
  full_name text,
  email text,
  document_id text,
  phone text,
  business_name text,
  category text,
  address text,
  rut_pdf_url text,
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
BEGIN
  IF v_actor_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión para consultar solicitudes de comercios.';
  END IF;

  IF NOT public.is_admin(v_actor_id) THEN
    RAISE EXCEPTION 'Solo el Administrador EcoRuta puede consultar comercios pendientes.';
  END IF;

  RETURN QUERY
  SELECT
    b.profile_id,
    p.full_name,
    p.email,
    p.document_id,
    p.phone,
    b.business_name,
    b.category,
    b.address,
    b.rut_pdf_url,
    b.status,
    b.created_at
  FROM public.businesses b
  JOIN public.profiles p ON p.id = b.profile_id
  WHERE b.status = 'pendiente'
  ORDER BY b.created_at ASC;
END;
$function$;

GRANT EXECUTE ON FUNCTION public.review_business_application(uuid, text, text) TO authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.list_pending_business_applications() TO authenticated, service_role;
