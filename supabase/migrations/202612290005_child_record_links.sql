-- Link shared family records to a child without allowing cross-family references.
alter table public.children
  add constraint children_family_id_id_unique unique (family_id, id);

alter table public.tasks add column if not exists child_id uuid;
alter table public.events add column if not exists child_id uuid;
alter table public.documents add column if not exists child_id uuid;

alter table public.tasks
  add constraint tasks_child_same_family_fk
  foreign key (family_id, child_id) references public.children(family_id, id);
alter table public.events
  add constraint events_child_same_family_fk
  foreign key (family_id, child_id) references public.children(family_id, id);
alter table public.documents
  add constraint documents_child_same_family_fk
  foreign key (family_id, child_id) references public.children(family_id, id);

create index if not exists tasks_family_child_idx on public.tasks(family_id, child_id);
create index if not exists events_family_child_idx on public.events(family_id, child_id);
create index if not exists documents_family_child_idx on public.documents(family_id, child_id);
