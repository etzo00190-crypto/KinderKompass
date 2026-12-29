-- KinderKomPass: harden the two-parent family boundary.
-- Membership changes are only allowed through the SECURITY DEFINER invite/create RPCs.
-- The unique index prevents one account from joining multiple families.
create unique index if not exists family_members_one_family_per_user_idx
  on public.family_members(user_id);

-- Serialize all membership additions on the family row and enforce the two-parent limit
-- even if a future RPC accidentally omits its own capacity check.
create or replace function public.enforce_family_parent_limit()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
declare
  current_count integer;
begin
  perform 1
  from public.families
  where id = new.family_id
  for update;

  if not found then
    raise exception 'Familie nicht gefunden.';
  end if;

  select count(*) into current_count
  from public.family_members
  where family_id = new.family_id;

  if current_count >= 2 then
    raise exception 'Diese Familie hat bereits zwei Elternkonten.';
  end if;

  return new;
end;
$$;

drop trigger if exists enforce_family_parent_limit_before_insert on public.family_members;
create trigger enforce_family_parent_limit_before_insert
before insert on public.family_members
for each row execute function public.enforce_family_parent_limit();

-- Never allow clients to add, change, or remove memberships directly.
-- Account creation and invitation acceptance use the controlled RPC functions.
do $$
declare
  policy_row record;
begin
  for policy_row in
    select policyname
    from pg_policies
    where schemaname = 'public' and tablename = 'family_members'
  loop
    execute format('drop policy if exists %I on public.family_members', policy_row.policyname);
  end loop;
end;
$$;

create policy "members can view their family membership" on public.family_members
for select to authenticated
using (public.is_family_member(family_id) or user_id = auth.uid());

-- Invitation hashes and metadata are only accessed inside the invite RPC functions.
do $$
declare
  policy_row record;
begin
  for policy_row in
    select policyname
    from pg_policies
    where schemaname = 'public' and tablename = 'family_invites'
  loop
    execute format('drop policy if exists %I on public.family_invites', policy_row.policyname);
  end loop;
end;
$$;

revoke all on function public.enforce_family_parent_limit() from public;
