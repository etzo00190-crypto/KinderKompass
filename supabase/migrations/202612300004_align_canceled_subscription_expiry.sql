-- Align paid-plan entitlement checks across OCR and document quotas.
-- A canceled subscription remains valid only until its explicit expiry date.
-- Active/grace-period rows with no expiry remain valid for non-expiring entitlements.

create or replace function public.consume_family_ocr_quota(p_family_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_period date := date_trunc('month', timezone('utc', now()))::date;
    v_plan text := 'basis';
    v_limit integer;
    v_used integer;
begin
    if auth.uid() is null then raise exception 'Bitte zuerst anmelden.'; end if;
    perform 1 from public.families where id = p_family_id for update;
    if not found then raise exception 'Familie nicht gefunden.'; end if;
    if not exists (
        select 1 from public.family_members
        where family_id = p_family_id and user_id = auth.uid()
    ) then raise exception 'Not a member of this family'; end if;

    select plan_key into v_plan
    from public.family_subscriptions
    where family_id = p_family_id
      and (
        (status in ('active', 'grace_period') and (expires_at is null or expires_at > now()))
        or (status = 'canceled' and expires_at > now())
      )
    limit 1;
    v_plan := coalesce(v_plan, 'basis');
    v_limit := case v_plan
        when 'basis' then 5
        when 'standard' then 25
        when 'pro' then 75
        when 'premium' then null
        else 5
    end;

    insert into public.family_usage_monthly (family_id, period_start)
    values (p_family_id, v_period)
    on conflict (family_id, period_start) do nothing;

    select ocr_count into v_used
    from public.family_usage_monthly
    where family_id = p_family_id and period_start = v_period
    for update;

    if v_limit is not null and v_used >= v_limit then
        raise exception 'LIMIT_REACHED:Das monatliche Kontingent für Texterkennungen ist ausgeschöpft.';
    end if;

    update public.family_usage_monthly
    set ocr_count = ocr_count + 1, updated_at = now()
    where family_id = p_family_id and period_start = v_period;

    return jsonb_build_object(
        'plan', v_plan, 'ocr_used', v_used + 1, 'ocr_limit', v_limit,
        'documents_used', (select documents_count from public.family_usage_monthly where family_id = p_family_id and period_start = v_period),
        'period_start', v_period
    );
end;
$$;

create or replace function public.check_family_document_quota_before_insert()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_period date := date_trunc('month', timezone('utc', now()))::date;
    v_plan text := 'basis';
    v_limit integer;
    v_used integer;
begin
    perform 1 from public.families where id = new.family_id for update;

    if exists (
        select 1 from public.documents
        where id = new.id and family_id = new.family_id
    ) then
        return new;
    end if;

    select plan_key into v_plan
    from public.family_subscriptions
    where family_id = new.family_id
      and (
        (status in ('active', 'grace_period') and (expires_at is null or expires_at > now()))
        or (status = 'canceled' and expires_at > now())
      )
    limit 1;
    v_plan := coalesce(v_plan, 'basis');
    v_limit := case v_plan
        when 'basis' then 10
        when 'standard' then 50
        when 'pro' then 150
        when 'premium' then null
        else 10
    end;

    insert into public.family_usage_monthly (family_id, period_start)
    values (new.family_id, v_period)
    on conflict (family_id, period_start) do nothing;

    select documents_count into v_used
    from public.family_usage_monthly
    where family_id = new.family_id and period_start = v_period
    for update;

    if v_limit is not null and v_used >= v_limit then
        raise exception 'LIMIT_REACHED:Das monatliche Dokumentenkontingent ist ausgeschöpft.';
    end if;
    return new;
end;
$$;

create or replace function public.increment_family_document_usage_after_insert()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_period date := date_trunc('month', timezone('utc', now()))::date;
begin
    insert into public.family_usage_monthly (family_id, period_start, documents_count)
    values (new.family_id, v_period, 1)
    on conflict (family_id, period_start)
    do update set documents_count = public.family_usage_monthly.documents_count + 1,
                  updated_at = now();
    return new;
end;
$$;
