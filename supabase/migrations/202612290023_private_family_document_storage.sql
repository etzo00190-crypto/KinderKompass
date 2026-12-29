-- KinderKomPass: private shared storage for original family documents.
-- Object path format: <family-uuid>/<document-uuid>.<extension>

insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
values (
  'family-documents',
  'family-documents',
  false,
  20971520,
  array['application/pdf', 'image/jpeg', 'image/png', 'image/webp']
)
on conflict (id) do update
set public = false,
    file_size_limit = 20971520,
    allowed_mime_types = excluded.allowed_mime_types;

drop policy if exists "Family parents can read original documents" on storage.objects;
create policy "Family parents can read original documents"
on storage.objects for select to authenticated
using (
  bucket_id = 'family-documents'
  and (storage.foldername(name))[1] ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
  and public.is_family_member(((storage.foldername(name))[1])::uuid)
);

drop policy if exists "Family parents can upload original documents" on storage.objects;
create policy "Family parents can upload original documents"
on storage.objects for insert to authenticated
with check (
  bucket_id = 'family-documents'
  and (storage.foldername(name))[1] ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
  and public.is_family_member(((storage.foldername(name))[1])::uuid)
);

drop policy if exists "Family parents can update original documents" on storage.objects;
create policy "Family parents can update original documents"
on storage.objects for update to authenticated
using (
  bucket_id = 'family-documents'
  and (storage.foldername(name))[1] ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
  and public.is_family_member(((storage.foldername(name))[1])::uuid)
)
with check (
  bucket_id = 'family-documents'
  and (storage.foldername(name))[1] ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
  and public.is_family_member(((storage.foldername(name))[1])::uuid)
);

drop policy if exists "Family parents can delete original documents" on storage.objects;
create policy "Family parents can delete original documents"
on storage.objects for delete to authenticated
using (
  bucket_id = 'family-documents'
  and (storage.foldername(name))[1] ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
  and public.is_family_member(((storage.foldername(name))[1])::uuid)
);
