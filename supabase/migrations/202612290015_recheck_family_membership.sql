-- KinderKomPass: recheck family membership after acquiring the family lock
-- before creating child profiles or replacement invitations.

create or replace function public.create_family_child(
  p_first_name text,
  p_school_or_daycare text default ''
)
returns uuid
language plpgsql
security definer
set search_path = public, auth
as $$
declare
  current_family uuid;
  new_child_id uuid;
begin
  if auth.uid() is null then
    raise exception 'Bitte zuerst anmelden.';
  end if;

  select family_id into current_family
  from public.family_members
  where user_id = auth.uid()
  limit 1;

  if current_family is null then
    raise exception 'Du bist noch mit keiner Familie verbunden.';
  end if;
  if nullif(trim(p_first_name), '') is null then
    raise exception 'Bitte einen Vornamen eingeben.';
  end if;

  perform 1 from public.families where id = current_family for update;
  if not found then
    raise exception 'Familie nicht gefunden.';
  end if;

  if not exists (
    select 1 from public.family_members
    where family_id = current_family and user_id = auth.uid()
  ) then
    raise exception 'Du bist nicht mehr mit dieser Familie verbunden.';
  end if;

  if exists (
    select 1 from public.children c
    where c.family_id = current_family and c.archived_at is null
      and lower(trim(c.first_name)) = lower(trim(p_first_name))
      and lower(trim(c.school_or_daycare)) = lower(trim(coalesce(p_school_or_daycare, '')))
  ) then
    raise exception 'Dieses Kinderprofil ist bereits vorhanden.';
  end if;

  insert into public.children(family_id, first_name, school_or_daycare)
  values (current_family, trim(p_first_name), coalesce(trim(p_school_or_daycare), ''))
  returning id into new_child_id;
  return new_child_id;
end;
$$;
revoke all on function public.create_family_child(text, text) from public;
grant execute on function public.create_family_child(text, text) to authenticated;

create or replace function public.create_family_invite()
returns table(invite_code text, expires_at timestamptz)
language plpgsql
security definer
set search_path = public, extensions, auth
as $$
declare
  current_family uuid;
  member_count integer;
  new_code text;
  new_expiry timestamptz := now() + interval '7 days';
begin
  if auth.uid() is null then
    raise exception 'Bitte zuerst anmelden.';
  end if;

  select family_id into current_family
  from public.family_members
  where user_id = auth.uid()
  limit 1;

  if current_family is null then
    raise exception 'Du bist noch mit keiner Familie verbunden.';
  end if;

  perform 1 from public.families where id = current_family for update;
  if not found then
    raise exception 'Familie nicht gefunden.';
  end if;

  if not exists (
    select 1 from public.family_members
    where family_id = current_family and user_id = auth.uid()
  ) then
    raise exception 'Du bist nicht mehr mit dieser Familie verbunden.';
  end if;

  select count(*) into member_count
  from public.family_members where family_id = current_family;

  if member_count >= 2 then
    raise exception 'Diese Familie hat bereits zwei Elternkonten.';
  end if;

  update public.family_invites set used_at = now()
  where family_id = current_family and used_at is null;

  new_code := upper(substr(encode(gen_random_bytes(8), 'hex'), 1, 10));
  insert into public.family_invites(family_id, code_hash, created_by, expires_at)
  values (current_family, encode(digest(new_code, 'sha256'), 'hex'), auth.uid(), new_expiry);

  return query select new_code, new_expiry;
end;
$$;
revoke all on function public.create_family_invite() from public;
grant execute on function public.create_family_invite() to authenticated;
