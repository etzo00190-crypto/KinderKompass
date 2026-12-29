-- KinderKomPass: allow an existing family parent to issue a fresh single-use invite.
-- Safe to run once in the Supabase SQL Editor.

create or replace function public.create_family_invite()
returns table(invite_code text, expires_at timestamptz)
language plpgsql
security definer
set search_path = public, extensions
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

  select fm.family_id into current_family
  from public.family_members fm
  where fm.user_id = auth.uid()
  limit 1;

  if current_family is null then
    raise exception 'Du bist noch mit keiner Familie verbunden.';
  end if;

  -- Serialisiert Einladungen und Beitritte für diese Familie.
  perform 1 from public.families where id = current_family for update;

  select count(*) into member_count
  from public.family_members
  where family_id = current_family;

  if member_count >= 2 then
    raise exception 'Diese Familie hat bereits zwei Elternkonten.';
  end if;

  -- Alte, noch ungenutzte Codes werden ungültig, sobald ein neuer erstellt wird.
  update public.family_invites
  set used_at = now()
  where family_id = current_family and used_at is null;

  new_code := upper(substr(encode(gen_random_bytes(8), 'hex'), 1, 10));

  insert into public.family_invites(family_id, code_hash, created_by, expires_at)
  values (
    current_family,
    encode(digest(new_code, 'sha256'), 'hex'),
    auth.uid(),
    new_expiry
  );

  return query select new_code, new_expiry;
end;
$$;

revoke all on function public.create_family_invite() from public;
grant execute on function public.create_family_invite() to authenticated;

-- Serialize joins against invitation replacement so a family can never exceed two parents.
create or replace function public.join_family_with_invite(p_code text)
returns uuid
language plpgsql
security definer
set search_path = public, extensions
as $$
declare
  invite_row public.family_invites%rowtype;
  target_family uuid;
  member_count integer;
begin
  if auth.uid() is null then raise exception 'Bitte zuerst anmelden.'; end if;
  if exists (select 1 from public.family_members where user_id = auth.uid()) then
    raise exception 'Dein Konto ist bereits mit einer Familie verbunden.';
  end if;

  select family_id into target_family
  from public.family_invites
  where code_hash = encode(digest(upper(trim(p_code)), 'sha256'), 'hex')
    and used_at is null and expires_at > now();

  if target_family is null then
    raise exception 'Einladungscode ungültig oder abgelaufen.';
  end if;

  -- Gleiche Sperrreihenfolge wie create_family_invite: zuerst Familie, dann Einladung.
  perform 1 from public.families where id = target_family for update;

  select * into invite_row
  from public.family_invites
  where family_id = target_family
    and code_hash = encode(digest(upper(trim(p_code)), 'sha256'), 'hex')
    and used_at is null and expires_at > now()
  for update;

  if not found then raise exception 'Einladungscode ungültig oder abgelaufen.'; end if;

  select count(*) into member_count
  from public.family_members where family_id = target_family;
  if member_count >= 2 then raise exception 'Diese Familie hat bereits zwei Elternkonten.'; end if;

  insert into public.family_members(family_id, user_id)
  values (target_family, auth.uid());

  update public.family_invites set used_at = now() where id = invite_row.id;
  return target_family;
end;
$$;
revoke all on function public.join_family_with_invite(text) from public;
grant execute on function public.join_family_with_invite(text) to authenticated;
