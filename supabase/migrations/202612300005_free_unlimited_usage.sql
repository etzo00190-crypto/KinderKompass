-- KinderKomPass: kostenloser Betrieb ohne monatliche Dokument- oder OCR-Limits.
-- Nutzungszähler bleiben für technische Statistiken erhalten; sie sperren keine Funktion.

create or replace function public.consume_family_ocr_quota(p_family_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = public, auth
as $$
declare
    v_period date := date_trunc('month', timezone('utc', now()))::date;
    v_used integer;
    v_documents integer;
begin
    if auth.uid() is null then
        raise exception 'Bitte zuerst anmelden.';
    end if;

    perform 1
    from public.families
    where id = p_family_id
    for update;

    if not found then
        raise exception 'Familie nicht gefunden.';
    end if;

    if not exists (
        select 1
        from public.family_members
        where family_id = p_family_id
          and user_id = auth.uid()
    ) then
        raise exception 'Not a member of this family';
    end if;

    insert into public.family_usage_monthly (family_id, period_start)
    values (p_family_id, v_period)
    on conflict (family_id, period_start) do nothing;

    update public.family_usage_monthly
    set ocr_count = ocr_count + 1,
        updated_at = now()
    where family_id = p_family_id
      and period_start = v_period
    returning ocr_count, documents_count
    into v_used, v_documents;

    return jsonb_build_object(
        'plan', 'free',
        'ocr_used', v_used,
        'ocr_limit', null,
        'documents_used', v_documents,
        'period_start', v_period
    );
end;
$$;

-- Die bisherige Dokumentenprüfung wird auf eine reine Existenzprüfung reduziert.
-- Die bestehende AFTER-INSERT-Statistik zählt weiterhin jedes neue Dokument.
create or replace function public.check_family_document_quota_before_insert()
returns trigger
language plpgsql
security definer
set search_path = public
as $$
begin
    perform 1
    from public.families
    where id = new.family_id
    for update;

    if not found then
        raise exception 'Familie nicht gefunden.';
    end if;

    return new;
end;
$$;

revoke all on function public.consume_family_ocr_quota(uuid) from public, anon;
grant execute on function public.consume_family_ocr_quota(uuid) to authenticated;

comment on function public.consume_family_ocr_quota(uuid) is
    'Zählt OCR-Nutzung je Familie und Monat, ohne ein Nutzungslimit durchzusetzen.';
comment on function public.check_family_document_quota_before_insert() is
    'Prüft die Familienreferenz, setzt aber kein monatliches Dokumentenlimit durch.';
