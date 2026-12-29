-- Family metadata is managed only by the authenticated family RPCs.
drop policy if exists "signed-in users can create families" on public.families;
drop policy if exists "family parents can update family" on public.families;
revoke insert, update, delete on public.families from anon, authenticated;

-- The membership helper is only needed by authenticated RLS policies.
revoke all on function public.is_family_member(uuid) from public;
grant execute on function public.is_family_member(uuid) to authenticated;
