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
