-- Kinderkompass: allow either parent in a family to update shared records.
-- Inserts remain attributed to the currently signed-in parent.

drop policy if exists "members manage tasks" on public.tasks;
drop policy if exists "tasks members can insert" on public.tasks;
drop policy if exists "tasks members can update" on public.tasks;
drop policy if exists "tasks members can delete" on public.tasks;
drop policy if exists "tasks members can select" on public.tasks;
create policy "tasks members can select" on public.tasks
for select to authenticated using (public.is_family_member(family_id));
create policy "tasks members can insert" on public.tasks
for insert to authenticated with check (public.is_family_member(family_id) and created_by = auth.uid());
create policy "tasks members can update" on public.tasks
for update to authenticated using (public.is_family_member(family_id))
with check (public.is_family_member(family_id));
create policy "tasks members can delete" on public.tasks
for delete to authenticated using (public.is_family_member(family_id));

drop policy if exists "members manage events" on public.events;
drop policy if exists "events members can insert" on public.events;
drop policy if exists "events members can update" on public.events;
drop policy if exists "events members can delete" on public.events;
drop policy if exists "events members can select" on public.events;
create policy "events members can select" on public.events
for select to authenticated using (public.is_family_member(family_id));
create policy "events members can insert" on public.events
for insert to authenticated with check (public.is_family_member(family_id) and created_by = auth.uid());
create policy "events members can update" on public.events
for update to authenticated using (public.is_family_member(family_id))
with check (public.is_family_member(family_id));
create policy "events members can delete" on public.events
for delete to authenticated using (public.is_family_member(family_id));

drop policy if exists "members manage documents" on public.documents;
drop policy if exists "documents members can insert" on public.documents;
drop policy if exists "documents members can update" on public.documents;
drop policy if exists "documents members can delete" on public.documents;
drop policy if exists "documents members can select" on public.documents;
create policy "documents members can select" on public.documents
for select to authenticated using (public.is_family_member(family_id));
create policy "documents members can insert" on public.documents
for insert to authenticated with check (public.is_family_member(family_id) and created_by = auth.uid());
create policy "documents members can update" on public.documents
for update to authenticated using (public.is_family_member(family_id))
with check (public.is_family_member(family_id));
create policy "documents members can delete" on public.documents
for delete to authenticated using (public.is_family_member(family_id));
