-- KinderKomPass: validate user-controlled text before it reaches shared tables.
-- The trigger also covers writes performed by SECURITY DEFINER RPC functions.

create or replace function public.validate_family_input()
returns trigger
language plpgsql
set search_path = public
as $$
begin
  if tg_table_name = 'families' then
    if nullif(trim(new.name), '') is null then
      raise exception 'Bitte einen Familiennamen eingeben.';
    end if;
    if char_length(new.name) > 100 then
      raise exception 'Der Familienname darf höchstens 100 Zeichen enthalten.';
    end if;
  elsif tg_table_name = 'children' then
    if nullif(trim(new.first_name), '') is null then
      raise exception 'Bitte einen Vornamen eingeben.';
    end if;
    if char_length(new.first_name) > 80 then
      raise exception 'Der Vorname darf höchstens 80 Zeichen enthalten.';
    end if;
    if char_length(coalesce(new.school_or_daycare, '')) > 200 then
      raise exception 'Kita oder Schule darf höchstens 200 Zeichen enthalten.';
    end if;
  elsif tg_table_name = 'tasks' then
    if nullif(trim(new.title), '') is null then
      raise exception 'Der Aufgabentitel darf nicht leer sein.';
    end if;
    if char_length(new.title) > 200 then
      raise exception 'Der Aufgabentitel darf höchstens 200 Zeichen enthalten.';
    end if;
    if new.recurrence not in ('none', 'weekly', 'monthly', 'yearly') then
      raise exception 'Ungültige Aufgaben-Wiederholung.';
    end if;
  elsif tg_table_name = 'events' then
    if nullif(trim(new.title), '') is null then
      raise exception 'Der Termintitel darf nicht leer sein.';
    end if;
    if char_length(new.title) > 200 then
      raise exception 'Der Termintitel darf höchstens 200 Zeichen enthalten.';
    end if;
    if char_length(coalesce(new.note, '')) > 10000 then
      raise exception 'Die Zusatzinfo darf höchstens 10.000 Zeichen enthalten.';
    end if;
    if new.recurrence not in ('none', 'weekly', 'monthly', 'yearly') then
      raise exception 'Ungültige Termin-Wiederholung.';
    end if;
  elsif tg_table_name = 'documents' then
    if nullif(trim(new.title), '') is null then
      raise exception 'Der Dokumenttitel darf nicht leer sein.';
    end if;
    if char_length(new.title) > 200 then
      raise exception 'Der Dokumenttitel darf höchstens 200 Zeichen enthalten.';
    end if;
    if char_length(coalesce(new.extracted_text, '')) > 250000 then
      raise exception 'Der erkannte Dokumenttext ist zu lang (maximal 250.000 Zeichen).';
    end if;
  end if;

  return new;
end;
$$;

revoke all on function public.validate_family_input() from public, anon, authenticated;

drop trigger if exists validate_family_input on public.families;
create trigger validate_family_input
before insert or update on public.families
for each row execute function public.validate_family_input();

drop trigger if exists validate_family_input on public.children;
create trigger validate_family_input
before insert or update on public.children
for each row execute function public.validate_family_input();

drop trigger if exists validate_family_input on public.tasks;
create trigger validate_family_input
before insert or update on public.tasks
for each row execute function public.validate_family_input();

drop trigger if exists validate_family_input on public.events;
create trigger validate_family_input
before insert or update on public.events
for each row execute function public.validate_family_input();

drop trigger if exists validate_family_input on public.documents;
create trigger validate_family_input
before insert or update on public.documents
for each row execute function public.validate_family_input();
