-- Asigna en user_roles únicamente el rol con el que se registró el usuario
-- Evita crear el rol 'citizen' de forma automática cuando la cuenta nace como reciclador, comercio u operador

CREATE OR REPLACE FUNCTION public.sync_user_roles_on_profile_insert()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path TO 'public'
AS $function$
BEGIN
  INSERT INTO public.user_roles (profile_id, role_code)
  VALUES (NEW.id, NEW.role_code)
  ON CONFLICT (profile_id, role_code) DO NOTHING;

  RETURN NEW;
END;
$function$;

-- Limpia el rol 'citizen' asignado automáticamente a cuentas que nunca tuvieron registro en public.citizens
DELETE FROM public.user_roles ur
WHERE ur.role_code = 'citizen'
  AND NOT EXISTS (
    SELECT 1 FROM public.citizens c WHERE c.profile_id = ur.profile_id
  )
  AND EXISTS (
    SELECT 1 FROM public.user_roles other
    WHERE other.profile_id = ur.profile_id
      AND other.role_code <> 'citizen'
  );

-- Corrige active_role y role_code para recicladores sin perfil ciudadano que quedaron apuntando a 'citizen'
UPDATE public.profiles p
SET
  role_code = 'recycler',
  active_role = 'recycler'
WHERE COALESCE(p.active_role, p.role_code) = 'citizen'
  AND NOT EXISTS (
    SELECT 1 FROM public.citizens c WHERE c.profile_id = p.id
  )
  AND EXISTS (
    SELECT 1 FROM public.recyclers r WHERE r.profile_id = p.id
  );
