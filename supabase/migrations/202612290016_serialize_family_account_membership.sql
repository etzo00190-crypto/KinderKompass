-- KinderKomPass: serialize family creation and invite joining per account.
-- Lock the auth user row before checking membership so two concurrent requests
-- cannot race into separate families or attempt multiple joins.

create or replace function public.create_family_with_invite(p_name text default 'Meine Familie')
returns table(family_id uuid, invite_code text)
language plpgsql
security definer
set search_path = public, extensions, auth
as $$
declare
  new_family_id uuid;
  new_code text;
begin
  if auth.uid() is null then
    raise exception 'Bitte zuerst anmelden.';
  end if;

  perform 1 from auth.users where id = auth.uid() for update;
  if not found then
    raise exception 'Benutzerkonto nicht gefunden.';
  end if;

  if exists (
    select 1 from public.family_members
    where user_id = auth.uid()
  ) then
    raise exception 'Du bist bereits mit einer Familie verbunden.';
  end if;

  insert into public.families(name, created_by)
  values (coalesce(nullif(trim(p_name), ''), 'Meine Familie'), auth.uid())
  returning id into new_family_id;

  insert into public.family_members(family_id, user_id)
  values (new_family_id, auth.uid());

  new_code := upper(substr(encode(gen_random_bytes(8), 'hex'), 1, 10));

  insert into public.family_invites(family_id, code_hash, created_by)
  values (
    new_family_id,
    encode(digest(new_code, 'sha256'), 'hex'),
    auth.uid()
  );

  return query select new_family_id, new_code;
end;
$$;

create or replace function public.join_family_with_invite(p_code text)
returns uuid
language plpgsql
security definer
set search_path = public, extensions, auth
as $$
declare
  invite_row public.family_invites%rowtype;
  target_family uuid;
  member_count integer;
  code_digest text;
begin
  if auth.uid() is null then
    raise exception 'Bitte zuerst anmelden.';
  end if;

  perform 1 from auth.users where id = auth.uid() for update;
  if not found then
    raise exception 'Benutzerkonto nicht gefunden.';
  end if;

  if exists (
    select 1 from public.family_members
    where user_id = auth.uid()
  ) then
    raise exception 'Dein Konto ist bereits mit einer Familie verbunden.';
  end if;

  code_digest := encode(digest(upper(trim(p_code)), 'sha256'), 'hex');

  select family_id into target_family
  from public.family_invites
  where code_hash = code_digest
    and used_at is null
    and expires_at > now();

  if target_family is null then
    raise exception 'Einladungscode ungültig oder abgelaufen.';
  end if;

  perform 1 from public.families
  where id = target_family for update;

  if not found then
    raise exception 'Familie nicht gefunden.';
  end if;

  select * into invite_row
  from public.family_invites
  where family_id = target_family
    and code_hash = code_digest
    and used_at is null
    and expires_at > now()
  for update;

  if not found then
    raise exception 'Einladungscode ungültig oder abgelaufen.';
  end if;

  select count(*) into member_count
  from public.family_members
  where family_id = target_family;

  if member_count >= 2 then
    raise exception 'Diese Familie hat bereits zwei Elternkonten.';
  end if;

  insert into public.family_members(family_id, user_id)
  values (target_family, auth.uid());

  update public.family_invites
  set used_at = now()
  where id = invite_row.id;

  return target_family;
end;
$$;

revoke all on function public.create_family_with_invite(text) from public;
revoke all on function public.join_family_with_invite(text) from public;
grant execute on function public.create_family_with_invite(text) to authenticated;
grant execute on function public.join_family_with_invite(text) to authenticated;
