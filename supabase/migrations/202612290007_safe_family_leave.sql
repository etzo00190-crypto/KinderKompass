-- Let an authenticated parent leave without exposing direct membership writes.
-- If the last parent leaves, remove the now-orphaned family and its dependent data.
create or replace function public.leave_family()
returns text
language plpgsql
security definer
set search_path = public
as $$
declare
  current_family uuid;
  remaining_members integer;
begin
  if auth.uid() is null then raise exception 'Bitte zuerst anmelden.'; end if;
  select family_id into current_family from public.family_members
  where user_id = auth.uid() limit 1;
  if current_family is null then raise exception 'Dein Konto ist mit keiner Familie verbunden.'; end if;

  -- Serialize leaving against joins and invite creation for this family.
  perform 1 from public.families where id = current_family for update;
  if not found then raise exception 'Familie nicht gefunden.'; end if;

  delete from public.family_members
  where family_id = current_family and user_id = auth.uid();
  select count(*) into remaining_members from public.family_members where family_id = current_family;

  if remaining_members = 0 then
    delete from public.families where id = current_family;
    return 'family_deleted';
  end if;
  return 'left_family';
end;
$$;
revoke all on function public.leave_family() from public;
grant execute on function public.leave_family() to authenticated;
