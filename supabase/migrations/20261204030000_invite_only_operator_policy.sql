-- Crea la tabla de invitaciones de operadores, bloquea el auto-registro privilegiado en handle_new_user
-- Política invite-only para operadores y roles administrativos
-- y previene el auto-escalamiento de role_code en public.profiles sin afectar ciudadanos, recicladores ni comercios

CREATE TABLE IF NOT EXISTS public.operator_invitations (
  id uuid NOT NULL DEFAULT gen_random_uuid(),
  email text NOT NULL,
  full_name text,
  document_id text,
  phone text,
  company_id uuid NOT NULL REFERENCES public.companies(id) ON DELETE CASCADE,
  operator_type text NOT NULL DEFAULT 'despachador'::text,
  vehicle_plate text,
  role_code text NOT NULL DEFAULT 'operator'::text,
  status text NOT NULL DEFAULT 'pendiente'::text,
  invited_by uuid REFERENCES public.profiles(id) ON DELETE SET NULL,
  expires_at timestamptz NOT NULL DEFAULT (now() + interval '7 days'),
  accepted_at timestamptz,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT operator_invitations_pkey PRIMARY KEY (id),
  CONSTRAINT operator_invitations_operator_type_check CHECK (
    operator_type = ANY (ARRAY['administrador_empresa'::text, 'despachador'::text, 'chofer'::text])
  ),
  CONSTRAINT operator_invitations_role_code_check CHECK (
    role_code = ANY (ARRAY['operator'::text, 'company_admin'::text])
  ),
  CONSTRAINT operator_invitations_status_check CHECK (
    status = ANY (ARRAY['pendiente'::text, 'aceptada'::text, 'revocada'::text, 'expirada'::text])
  )
);

-- Garantiza una sola invitación pendiente activa por correo electrónico
CREATE UNIQUE INDEX IF NOT EXISTS idx_operator_invitations_pending_email
  ON public.operator_invitations (lower(email))
  WHERE status = 'pendiente';

CREATE INDEX IF NOT EXISTS idx_operator_invitations_company_status
  ON public.operator_invitations (company_id, status);

CREATE INDEX IF NOT EXISTS idx_operator_invitations_invited_by
  ON public.operator_invitations (invited_by);

DROP TRIGGER IF EXISTS update_operator_invitations_updated_at ON public.operator_invitations;
CREATE TRIGGER update_operator_invitations_updated_at
  BEFORE UPDATE ON public.operator_invitations
  FOR EACH ROW
  EXECUTE FUNCTION public.update_updated_at_column();

ALTER TABLE public.operator_invitations ENABLE ROW LEVEL SECURITY;

DROP POLICY IF EXISTS "Administrador EcoRuta gestiona invitaciones de operadores" ON public.operator_invitations;
CREATE POLICY "Administrador EcoRuta gestiona invitaciones de operadores" ON public.operator_invitations
  FOR ALL TO authenticated
  USING (public.is_admin((SELECT auth.uid())))
  WITH CHECK (public.is_admin((SELECT auth.uid())));

DROP POLICY IF EXISTS "Administrador de empresa gestiona invitaciones de su empresa" ON public.operator_invitations;
CREATE POLICY "Administrador de empresa gestiona invitaciones de su empresa" ON public.operator_invitations
  FOR ALL TO authenticated
  USING (public.is_company_owner(company_id, (SELECT auth.uid())))
  WITH CHECK (public.is_company_owner(company_id, (SELECT auth.uid())));

-- Actualiza handle_new_user para exigir invitación válida en registros de operator, company_admin y admin
CREATE OR REPLACE FUNCTION public.handle_new_user()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
DECLARE
  v_role_code text;
  v_full_name text;
  v_document_id text;
  v_phone text;
  v_neighborhood text;
  v_business_name text;
  v_category text;
  v_address text;
  v_rut_url text;
  v_association text;
  v_company_id text;
  v_id_doc_url text;
  v_operator_type text;
  v_vehicle_plate text;
  v_invitation record;
  v_invitation_id uuid;
BEGIN
  v_role_code := COALESCE(NULLIF(TRIM(NEW.raw_user_meta_data->>'role_code'), ''), 'citizen');
  v_full_name := COALESCE(
    NULLIF(TRIM(NEW.raw_user_meta_data->>'full_name'), ''),
    NULLIF(TRIM(NEW.raw_user_meta_data->>'name'), ''),
    split_part(NEW.email, '@', 1)
  );
  v_document_id := NULLIF(TRIM(NEW.raw_user_meta_data->>'document_id'), '');
  v_phone := NULLIF(TRIM(NEW.raw_user_meta_data->>'phone'), '');

  -- Política invite-only para roles administrativos y operativos
  IF v_role_code = 'admin' THEN
    IF NEW.invited_at IS NULL AND COALESCE((NEW.raw_app_meta_data->>'system_provisioned')::boolean, false) = false THEN
      RAISE EXCEPTION 'El registro de administradores requiere autorización del sistema.';
    END IF;
  ELSIF v_role_code IN ('operator', 'company_admin') THEN
    SELECT *
      INTO v_invitation
    FROM public.operator_invitations oi
    WHERE lower(oi.email) = lower(NEW.email)
      AND oi.status = 'pendiente'
      AND oi.expires_at > now()
    ORDER BY oi.created_at DESC
    LIMIT 1
    FOR UPDATE;

    IF NOT FOUND AND NEW.invited_at IS NULL THEN
      RAISE EXCEPTION 'El registro de operadores requiere una invitación activa de una empresa o administrador.';
    END IF;

    IF FOUND THEN
      v_invitation_id := v_invitation.id;
      v_role_code := v_invitation.role_code;
      v_full_name := COALESCE(NULLIF(TRIM(v_invitation.full_name), ''), v_full_name);
      v_document_id := COALESCE(NULLIF(TRIM(v_invitation.document_id), ''), v_document_id);
      v_phone := COALESCE(NULLIF(TRIM(v_invitation.phone), ''), v_phone);
      v_company_id := v_invitation.company_id::text;
      v_operator_type := v_invitation.operator_type;
      v_vehicle_plate := v_invitation.vehicle_plate;
    ELSE
      v_company_id := NULLIF(TRIM(NEW.raw_user_meta_data->>'company_id'), '');
      v_operator_type := COALESCE(NULLIF(TRIM(NEW.raw_user_meta_data->>'operator_type'), ''), 'despachador');
      v_vehicle_plate := NULLIF(TRIM(NEW.raw_user_meta_data->>'vehicle_plate'), '');
    END IF;
  END IF;

  -- Inserta o actualiza el perfil base sin restricción de RLS
  INSERT INTO public.profiles (
    id,
    document_id,
    role_code,
    active_role,
    full_name,
    email,
    phone,
    must_change_password
  ) VALUES (
    NEW.id,
    v_document_id,
    v_role_code,
    v_role_code,
    v_full_name,
    NEW.email,
    v_phone,
    COALESCE((NEW.raw_user_meta_data->>'must_change_password')::boolean, true)
  )
  ON CONFLICT (id) DO UPDATE SET
    document_id = COALESCE(EXCLUDED.document_id, public.profiles.document_id),
    full_name = EXCLUDED.full_name,
    email = EXCLUDED.email,
    phone = COALESCE(EXCLUDED.phone, public.profiles.phone);

  -- Inserta registro en la tabla de rol correspondiente
  IF v_role_code = 'citizen' THEN
    v_neighborhood := NULLIF(TRIM(NEW.raw_user_meta_data->>'neighborhood'), '');

    INSERT INTO public.citizens (
      profile_id,
      neighborhood
    ) VALUES (
      NEW.id,
      v_neighborhood
    )
    ON CONFLICT (profile_id) DO UPDATE SET
      neighborhood = COALESCE(EXCLUDED.neighborhood, public.citizens.neighborhood);

  ELSIF v_role_code = 'recycler' THEN
    v_association := NULLIF(TRIM(NEW.raw_user_meta_data->>'association_name'), '');
    v_company_id := NULLIF(TRIM(NEW.raw_user_meta_data->>'company_id'), '');
    v_id_doc_url := NULLIF(TRIM(NEW.raw_user_meta_data->>'id_document_pdf_url'), '');

    INSERT INTO public.recyclers (
      profile_id,
      phone,
      association_name,
      company_id,
      id_document_pdf_url,
      status
    ) VALUES (
      NEW.id,
      v_phone,
      v_association,
      CASE WHEN v_company_id IS NOT NULL THEN v_company_id::uuid ELSE NULL END,
      v_id_doc_url,
      'pendiente'
    )
    ON CONFLICT (profile_id) DO UPDATE SET
      phone = COALESCE(EXCLUDED.phone, public.recyclers.phone),
      association_name = COALESCE(EXCLUDED.association_name, public.recyclers.association_name),
      company_id = COALESCE(EXCLUDED.company_id, public.recyclers.company_id),
      id_document_pdf_url = COALESCE(EXCLUDED.id_document_pdf_url, public.recyclers.id_document_pdf_url);

  ELSIF v_role_code = 'business' THEN
    v_business_name := COALESCE(NULLIF(TRIM(NEW.raw_user_meta_data->>'business_name'), ''), v_full_name);
    v_category := NULLIF(TRIM(NEW.raw_user_meta_data->>'category'), '');
    v_address := NULLIF(TRIM(NEW.raw_user_meta_data->>'address'), '');
    v_rut_url := NULLIF(TRIM(NEW.raw_user_meta_data->>'rut_pdf_url'), '');

    INSERT INTO public.businesses (
      profile_id,
      business_name,
      category,
      address,
      rut_pdf_url,
      status
    ) VALUES (
      NEW.id,
      v_business_name,
      v_category,
      v_address,
      v_rut_url,
      'pendiente'
    )
    ON CONFLICT (profile_id) DO UPDATE SET
      business_name = COALESCE(EXCLUDED.business_name, public.businesses.business_name),
      category = COALESCE(EXCLUDED.category, public.businesses.category),
      address = COALESCE(EXCLUDED.address, public.businesses.address),
      rut_pdf_url = COALESCE(EXCLUDED.rut_pdf_url, public.businesses.rut_pdf_url);

  ELSIF v_role_code IN ('operator', 'company_admin') AND v_company_id IS NOT NULL THEN
    INSERT INTO public.operators (
      profile_id,
      company_id,
      operator_type,
      vehicle_plate
    ) VALUES (
      NEW.id,
      v_company_id::uuid,
      COALESCE(v_operator_type, 'despachador'),
      v_vehicle_plate
    )
    ON CONFLICT (profile_id) DO UPDATE SET
      company_id = EXCLUDED.company_id,
      operator_type = EXCLUDED.operator_type,
      vehicle_plate = COALESCE(EXCLUDED.vehicle_plate, public.operators.vehicle_plate);

    IF v_invitation_id IS NOT NULL THEN
      UPDATE public.operator_invitations
      SET status = 'aceptada',
          accepted_at = now()
      WHERE id = v_invitation_id;
    END IF;
  END IF;

  RETURN NEW;
END;
$function$;

-- Impide que un usuario autenticado se auto-asigne un rol no aprobado modificando profiles directamente
CREATE OR REPLACE FUNCTION public.prevent_privilege_escalation_on_profiles()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
DECLARE
  v_actor_id uuid := auth.uid();
BEGIN
  -- Permite operaciones administrativas de servidor, migraciones o administradores EcoRuta
  IF v_actor_id IS NULL OR public.is_admin(v_actor_id) THEN
    RETURN NEW;
  END IF;

  IF NEW.role_code IS DISTINCT FROM OLD.role_code THEN
    IF NOT EXISTS (
      SELECT 1
      FROM public.user_roles ur
      WHERE ur.profile_id = OLD.id
        AND ur.role_code = NEW.role_code
    ) THEN
      RAISE EXCEPTION 'No tiene permisos para asignarse el rol %.', NEW.role_code;
    END IF;
  END IF;

  IF NEW.active_role IS DISTINCT FROM OLD.active_role AND NEW.active_role IS NOT NULL THEN
    IF NOT EXISTS (
      SELECT 1
      FROM public.user_roles ur
      WHERE ur.profile_id = OLD.id
        AND ur.role_code = NEW.active_role
    ) THEN
      RAISE EXCEPTION 'No tiene permisos para activar el rol %.', NEW.active_role;
    END IF;
  END IF;

  RETURN NEW;
END;
$function$;

DROP TRIGGER IF EXISTS trg_prevent_privilege_escalation_on_profiles ON public.profiles;
CREATE TRIGGER trg_prevent_privilege_escalation_on_profiles
  BEFORE UPDATE ON public.profiles
  FOR EACH ROW
  EXECUTE FUNCTION public.prevent_privilege_escalation_on_profiles();

-- RPC para que administradores EcoRuta o dueños de empresa registren invitaciones de operadores
CREATE OR REPLACE FUNCTION public.create_operator_invitation(
  p_email text,
  p_company_id uuid,
  p_operator_type text DEFAULT 'despachador',
  p_full_name text DEFAULT NULL,
  p_document_id text DEFAULT NULL,
  p_phone text DEFAULT NULL,
  p_vehicle_plate text DEFAULT NULL,
  p_role_code text DEFAULT 'operator'
)
RETURNS json
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public', 'auth'
AS $function$
DECLARE
  v_actor_id uuid := auth.uid();
  v_clean_email text := lower(NULLIF(TRIM(p_email), ''));
  v_invitation_id uuid;
BEGIN
  IF v_actor_id IS NULL THEN
    RAISE EXCEPTION 'Debe iniciar sesión para crear invitaciones de operadores.';
  END IF;

  IF NOT (public.is_admin(v_actor_id) OR public.is_company_owner(p_company_id, v_actor_id)) THEN
    RAISE EXCEPTION 'Solo el administrador EcoRuta o el dueño de la empresa pueden invitar operadores.';
  END IF;

  IF v_clean_email IS NULL OR position('@' IN v_clean_email) = 0 THEN
    RAISE EXCEPTION 'Debe indicar un correo electrónico válido.';
  END IF;

  IF p_operator_type NOT IN ('administrador_empresa', 'despachador', 'chofer') THEN
    RAISE EXCEPTION 'Tipo de operador inválido: %.', p_operator_type;
  END IF;

  IF p_role_code NOT IN ('operator', 'company_admin') THEN
    RAISE EXCEPTION 'Rol de invitación inválido: %.', p_role_code;
  END IF;

  IF NOT EXISTS (SELECT 1 FROM public.companies c WHERE c.id = p_company_id AND c.is_active = true) THEN
    RAISE EXCEPTION 'La empresa indicada no existe o no está activa.';
  END IF;

  -- Revoca invitaciones pendientes anteriores del mismo correo antes de emitir la nueva
  UPDATE public.operator_invitations
  SET status = 'revocada'
  WHERE lower(email) = v_clean_email
    AND status = 'pendiente';

  INSERT INTO public.operator_invitations (
    email,
    full_name,
    document_id,
    phone,
    company_id,
    operator_type,
    vehicle_plate,
    role_code,
    invited_by,
    status
  ) VALUES (
    v_clean_email,
    NULLIF(TRIM(p_full_name), ''),
    NULLIF(TRIM(p_document_id), ''),
    NULLIF(TRIM(p_phone), ''),
    p_company_id,
    p_operator_type,
    NULLIF(TRIM(p_vehicle_plate), ''),
    p_role_code,
    v_actor_id,
    'pendiente'
  )
  RETURNING id INTO v_invitation_id;

  RETURN json_build_object(
    'success', true,
    'invitation_id', v_invitation_id,
    'email', v_clean_email,
    'company_id', p_company_id,
    'operator_type', p_operator_type,
    'role_code', p_role_code,
    'status', 'pendiente'
  );
END;
$function$;

GRANT EXECUTE ON FUNCTION public.create_operator_invitation(text, uuid, text, text, text, text, text, text) TO authenticated, service_role;
