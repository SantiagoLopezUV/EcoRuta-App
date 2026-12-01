-- Permite al reciclador leer las publicaciones que reservó, completó o canceló
-- Usa una función SECURITY DEFINER para evitar recursión entre las políticas de listings y recycler_pickups

CREATE OR REPLACE FUNCTION public.is_listing_picked_by_recycler(p_listing_id uuid, p_user_id uuid)
RETURNS boolean
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path TO 'public'
AS $$
  SELECT EXISTS (
    SELECT 1 FROM public.recycler_pickups
    WHERE listing_id = p_listing_id AND recycler_id = p_user_id
  );
$$;

REVOKE ALL ON FUNCTION public.is_listing_picked_by_recycler(uuid, uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.is_listing_picked_by_recycler(uuid, uuid) TO authenticated, service_role;

DROP POLICY IF EXISTS "Recicladores ven ofertas de sus recolecciones" ON public.recyclable_material_listings;

CREATE POLICY "Recicladores ven ofertas de sus recolecciones"
ON public.recyclable_material_listings
FOR SELECT
TO authenticated
USING (public.is_listing_picked_by_recycler(id, (SELECT auth.uid())));
