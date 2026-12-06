# Onboarding Flows

An **Onboarding Flow** is an ordered checklist of steps that takes a person (usually a lead) from "just captured" to "set up and enrolled". Admins build flows, staff and learners fill in the steps, and each step can grant roles, send login credentials, enrol into a course and fire workflows.

- Backend: `admin_core_service/.../features/onboarding/`
- Migrations: `V383__Onboarding_tables.sql`, `V393__Onboarding_instance_resolved_subject.sql`, `V534__onboarding_role_access_custom_roles.sql`
- Admin UI: `frontend-admin-dashboard/src/routes/audience-manager/onboarding/`, student side-view `student-onboarding/`, `dashboard/-components/OnboardingTrackerWidget.tsx`, `settings/-components/OnboardingSettings.tsx`
- Learner UI: `frontend-learner-dashboard-app/src/routes/profile/onboarding/`

---

## 1. End-to-end flow

```
 ┌──────────────── CONFIGURE (Admin only) ────────────────┐
 │ Settings → enable ONBOARDING_SETTING                   │
 │ Audience Manager → Onboarding → Create flow (DRAFT)    │
 │ Add steps: fields, role access, course pool,           │
 │            grant STUDENT / send credentials, triggers  │
 │ Set flow ACTIVE                                        │
 └───────────────────────────┬────────────────────────────┘
                             ▼
 ┌──────────────── START (Staff with a grant in the flow) ┐
 │ Lead/student side-view → Onboarding tab → Start flow   │
 │ → onboarding_instance (IN_PROGRESS, MANUAL)            │
 │ → fires ONBOARDING_FLOW_STARTED                        │
 │ → enters first ACTIVE step                             │
 └───────────────────────────┬────────────────────────────┘
                             ▼
 ┌──────────────── EACH STEP ─────────────────────────────┐
 │ enter  → step_instance IN_PROGRESS                     │
 │          fires ONBOARDING_STEP_ENTERED                 │
 │          (auto-complete if "skip if already enrolled") │
 │ save   → partial values stored, status unchanged       │
 │ submit → mandatory check over ALL saved values         │
 │          parent resolution (if is_parent)              │
 │          create student / enrol (if create_student)    │
 │          grant STUDENT role / send credentials         │
 │          fires ONBOARDING_STEP_COMPLETED               │
 │ skip   → only if step is optional (admin only)         │
 │          fires ONBOARDING_STEP_SKIPPED                 │
 │ → advance to next ACTIVE step by step_order            │
 └───────────────────────────┬────────────────────────────┘
                             ▼
 ┌──────────────── FINISH ────────────────────────────────┐
 │ No next step → instance COMPLETED, current_step = null │
 │ fires ONBOARDING_FLOW_COMPLETED                        │
 │ Learner keeps a read-only "My onboarding details" view │
 └────────────────────────────────────────────────────────┘
```

---

## 2. Feature toggle

Institute setting **`ONBOARDING_SETTING`** (`{ "enabled": true|false }`, default **off**).

- Admin dashboard: `Settings → Onboarding` (`OnboardingSettings.tsx`, `useOnboardingSettings`). Gates the Audience Manager menu entry, the side-view tab and the dashboard widget.
- Learner app: `services/onboarding-settings.ts → isOnboardingEnabled()` gates the **Onboarding** entry in the profile/hamburger menu (`/profile/onboarding`).

---

## 3. Data model

| Table | Purpose | Key columns |
|---|---|---|
| `onboarding_flow` | Flow definition | `institute_id`, `name`, `status` (DRAFT / ACTIVE / ARCHIVED), `start_mode` (MANUAL / AUTO / BOTH, UI metadata only) |
| `onboarding_step` | Ordered step in a flow | `flow_id`, `step_order` (UNIQUE per flow, incl. archived), `step_type` (FORM), `step_type_config` JSON, `is_optional`, `grants_student_role`, `sends_login_credentials`, `role_access` JSON, `fields_config` JSON, `status` (ACTIVE / ARCHIVED) |
| `onboarding_instance` | One run of a flow for one person | `flow_id`, `subject_user_id`, `resolved_subject_user_id`, `current_step_id`, `status` (IN_PROGRESS / COMPLETED / ABANDONED / CANCELLED), `started_by` (MANUAL / AUTO), `started_by_user_id` |
| `onboarding_step_instance` | Progress on one step of one run | `onboarding_instance_id`, `step_id`, `status` (PENDING / IN_PROGRESS / COMPLETED / SKIPPED), `entered_at`, `completed_at`, `completed_by_user_id`, `completed_by_role` (VARCHAR 64), `skip_reason` |

Submitted answers live in the shared custom-fields store, not in onboarding tables:

- `custom_field_values` with `source_type = ONBOARDING_STEP_INSTANCE`, `source_id = <step_instance_id>`, `type = ONBOARDING_STEP`, `type_id = <step_id>`.
- Each field on a step is an `institute_custom_fields` mapping with `type = ONBOARDING_STEP`, `type_id = <step_id>`.

### Subject identity

- `subject_user_id` is an auth_service `users.id` (no FK). It is the one identifier that is stable across "lead" and "student". It is set once and **never changes** — it decides which side-view the instance shows under.
- `resolved_subject_user_id` is set the first time a step is filled **on a parent's behalf** and the real child account is created/linked (see §7).
- `getEffectiveSubjectUserId()` = resolved subject if set, else subject. **Every identity side effect** (role grant, credentials, enrolment) targets the effective subject.

---

## 4. Building a flow (Admin)

UI: `Audience Manager → Onboarding` (`onboarding-flows-page.tsx`, `create-flow-dialog.tsx`) → open a flow (`/$flowId`, `onboarding-flow-builder-page.tsx`).

1. **Create flow** → status `DRAFT`.
2. **Add steps** (`step-dialog.tsx`):
   - **Name**, **Optional** (can be skipped).
   - **Fields** (`step-field-config-editor.tsx`): attach an existing custom field from the institute catalog or create one inline. Per field: order, mandatory, hidden, per-role access.
   - **Role access** (`role-access-grid.tsx`): step-level default `can_view / can_edit` per role. Roles can be ADMIN, STUDENT, PARENT **or any institute role** (e.g. COUNSELLOR, custom roles).
   - **Side effects**: *Grant STUDENT role*, *Send login credentials*.
   - **Assign course** (`step_type_config.create_student = true`): course pool and "skip if already enrolled".
   - **Workflow triggers** (`step-workflow-triggers-card.tsx`): attach workflows on ENTERED / COMPLETED / SKIPPED.
3. **Reorder** steps by drag-and-drop.
4. Set flow **ACTIVE**.

### `step_type_config` (FORM)

```json
{
  "create_student": true,
  "package_session_ids": ["<ps-id>", "<ps-id>"],
  "skip_if_already_enrolled": true
}
```

| Key | Meaning |
|---|---|
| `create_student` | Completing the step ensures STUDENT role + `student` row and enrols into a course |
| `package_session_ids` | Course pool. Empty = completer picks **any** course; non-empty = must pick from the pool (validated server-side) |
| `skip_if_already_enrolled` | If the subject already has an ACTIVE enrolment anywhere in the institute, no course pick is needed and the step **auto-completes on entry** |

### `fields_config` (the authority for a step's fields)

```json
[
  {
    "institute_custom_field_id": "<mapping-id>",
    "field_order": 1,
    "is_mandatory": true,
    "is_hidden": false,
    "role_access": [
      { "role_key": "STUDENT", "can_view": true, "can_edit": true },
      { "role_key": "COUNSELLOR", "can_view": true, "can_edit": false }
    ]
  }
]
```

> **Keys must be snake_case.** `OnboardingStepFieldConfigDTO` uses `@JsonNaming(SnakeCase)` and parse errors are swallowed — camelCase JSON silently produces a form with **no fields**.

`role_access` on the step uses the same `{role_key, can_view, can_edit}` shape.

### Save behaviour

- `step_order` is always server-derived (`max + 1`), because the unique constraint also counts archived steps.
- Attaching a catalog field always creates/reuses a mapping **scoped to this step** (`type = ONBOARDING_STEP, type_id = stepId`); the catalog row id is never reused directly.
- Removing a field from a step **soft-deletes** its mapping (`deactivateMappingsNotIn`), so the builder (reads mappings) and forms (read `fields_config`) stay in sync. Existing answers are kept; re-adding the field brings them back.
- Deleting a step = `ARCHIVED`. Archiving a flow = `ARCHIVED`.
- Reorder runs in two phases (temporary negative orders, then real ones) to avoid unique-constraint collisions.
- Workflow triggers are saved as `workflow_trigger` rows (`event_id = stepId`, `event_applied_type = ONBOARDING_STEP`). The saved list is authoritative; removed ones are flipped to INACTIVE, not deleted (fired triggers are FK-referenced by `workflow_execution`).

---

## 5. Running a flow

### Starting

- Staff start a flow from the **lead/student side-view → Onboarding** tab (`student-onboarding-profile.tsx`): `POST /onboarding/instances { flow_id, subject_user_id }`.
- Creates the instance (`IN_PROGRESS`, `started_by = MANUAL`), fires `ONBOARDING_FLOW_STARTED`, and enters the first ACTIVE step.
- **Auto-start is not wired yet.** `start_mode = AUTO/BOTH` and `started_by = AUTO` exist, and code comments mention a `START_ONBOARDING_FLOW` workflow node, but no such node handler exists today. All instances are started manually.

### Entering a step

1. Reuse or create the step-instance row → `IN_PROGRESS`, `entered_at = now`.
2. `instance.current_step_id = step.id`.
3. Fire `ONBOARDING_STEP_ENTERED`.
4. If the step is `create_student` + `skip_if_already_enrolled` and the subject is already enrolled → auto-submit as `SYSTEM_AUTO` / ADMIN. If another mandatory field is still empty, it just stays IN_PROGRESS.

### Save (partial)

`POST .../step-instances/{id}/save` — stores the values the caller may edit, **no mandatory check, no status change**. This lets a step be shared across roles (e.g. admin enters tracking id + vendor, student later answers "received?"). Saving on an already COMPLETED/SKIPPED step returns 400.

### Submit / Complete

`POST .../complete` (staff) or `.../submit` (learner):

1. Already COMPLETED/SKIPPED → idempotent no-op (no repeated emails or triggers).
2. Permission: a non-ADMIN must have an editable field on the step (`isActionableForRole`). `is_parent = true` in the payload is **ADMIN only**.
3. Parent resolution if requested (§7).
4. For each field in `fields_config`:
   - Edit permission is re-checked server-side; values for fields the caller can't edit are ignored.
   - Mandatory check uses **new value or any value already saved by anyone**. Hidden fields are never mandatory.
   - Only newly provided values are written.
5. Missing mandatory → `400 Missing mandatory field(s): <names>` (values from this call are still saved).
6. `create_student` → course pick (`payload.package_session_id`) validated against the pool → ensure STUDENT role, `student` row, and an ACTIVE `student_session_institute_group_mapping` (`source = ONBOARDING`, `type = ONBOARDING_STEP`, `type_id = stepId`). No duplicate enrolment if one already exists.
7. Step-instance → `COMPLETED`, stamps `completed_by_user_id` / `completed_by_role`.
8. Side effects on the effective subject: **grant STUDENT role**, **send login credentials** (email only — users without an email are logged and skipped).
9. Fire `ONBOARDING_STEP_COMPLETED`, then advance.

### Skip

`POST .../skip { reason }` — only for `is_optional` steps, staff with edit on the step (stamped as `completed_by_role = ADMIN`). Sets SKIPPED with reason, fires `ONBOARDING_STEP_SKIPPED`, advances.

### Advance / Finish

Next ACTIVE step with a higher `step_order` is entered. If none: instance `COMPLETED`, `completed_at = now`, `current_step_id = null`, fire `ONBOARDING_FLOW_COMPLETED`.

### Submit payload

```json
{
  "payload": {
    "<institute_custom_field_id>": "value",
    "package_session_id": "<ps-id>",
    "is_parent": "true",
    "student_full_name": "Child Name",
    "student_email": "child@example.com",
    "student_mobile_number": "9xxxxxxxxx"
  }
}
```

Reserved keys: `package_session_id`, `is_parent`, `student_full_name`, `student_email`, `student_mobile_number`. Everything else is keyed by `institute_custom_field_id`.

---

## 6. Access control

### Configure vs run

| Action | Who |
|---|---|
| Create / update / archive flows and steps, reorder, set triggers | **ADMIN** only |
| Read a flow + its steps, start an instance, view an instance | Staff with **any grant in that flow** |
| Dashboard, status counts, a subject's side-view list | Staff with **any grant in any ACTIVE flow** of the institute |
| List flows | Any staff; non-admins only see flows they have a grant in (feeds the "start a flow" picker) |
| Save / complete / skip a step | Staff whose resolved role can edit on that step (view-only roles get 403) |
| Fill on a parent's behalf (`is_parent`) | **ADMIN** only (it creates an account) |

A staff member whose roles appear in no step grid anywhere gets **403**.

### Which role a staff caller acts as

`resolveStaffRoleKeyForStep`:

1. Holds ADMIN → acts as **ADMIN** (full access, always).
2. Otherwise, from the step-level grid **and** every field-level grid, pick the caller's role with the best access (edit > view > none).
3. None → 403.

That one role is used for every check in the request and is stamped into `completed_by_role`. Role names are matched case-insensitively (`ADMIN` and `Admin` both exist in auth_service; the counsellor role is `COUNSELLOR`).

### Field access resolution

1. ADMIN → view + edit.
2. Field-level entry for the role → use it.
3. Else step-level entry for the role → use it.
4. Else default → **view yes, edit no**.

Fields the role can't view are left out of the response entirely. `is_hidden` fields are never shown to anyone.

### Actionable step (`isActionableForRole`)

- `create_student` steps are **never** actionable for STUDENT/PARENT (a lead can't enrol themselves). Staff roles granted edit can.
- Step with no visible fields → actionable if step-level access is view + edit.
- Otherwise → actionable if at least one visible field is view + edit for the role.

The learner app uses this (`learner_can_act`) to show "your turn" vs "waiting on the institute".

### Learner side

Learner endpoints never take a subject id; they read the caller from the JWT. The caller may act on an instance if they are:

- the subject, or the resolved subject, or
- the linked parent (`users.linked_parent_id`) of either.

Role is **PARENT** if the caller's user has `is_parent = true`, else **STUDENT**. A parent's instance list includes all linked children's instances.

---

## 7. Filling on a parent's behalf

Leads are often captured against a parent. When an admin completes an identity-touching step (grants STUDENT, sends credentials, or `create_student`) with `is_parent = true`:

1. The instance row is locked (`SELECT … FOR UPDATE`) so double clicks don't create two children.
2. If `resolved_subject_user_id` is already set → skip (no second child).
3. Requires `student_full_name` and `student_email` or `student_mobile_number`.
4. `ParentLinkService.link` (`PARENT_ADDS_STUDENT`, `CREATE_NEW`, anchor = original subject) creates/links the child.
5. `resolved_subject_user_id = child`. From now on every role grant, credential email and enrolment targets the child, while the instance stays visible on the parent's/lead's side-view.

---

## 8. Workflow integration

| Event | `event_id` | Context keys |
|---|---|---|
| `ONBOARDING_FLOW_STARTED` | flow id | `instituteId`, `subjectUserId`, `onboardingInstanceId`, `flowId`, `changeType` |
| `ONBOARDING_FLOW_COMPLETED` | flow id | same |
| `ONBOARDING_STEP_ENTERED` | step id | above + `stepId`, `stepName` |
| `ONBOARDING_STEP_COMPLETED` | step id | same |
| `ONBOARDING_STEP_SKIPPED` | step id | same |

Step triggers are attached in the step builder. Trigger failures are logged and never block the step. Note the context carries `subjectUserId` (original subject), not the resolved child.

---

## 9. Screens

**Admin dashboard**

| Screen | File |
|---|---|
| Flow list + create | `audience-manager/onboarding/-components/onboarding-flows-page.tsx`, `create-flow-dialog.tsx` |
| Flow builder | `onboarding-flow-builder-page.tsx`, `step-dialog.tsx`, `step-field-config-editor.tsx`, `role-access-grid.tsx`, `step-workflow-triggers-card.tsx` |
| Instance dashboard (filter by flow / status, status cards) | `onboarding-dashboard-page.tsx` |
| Home dashboard widget | `dashboard/-components/OnboardingTrackerWidget.tsx` |
| Lead/student side-view tab: start flow, fill / save / complete / skip steps, view submitted form | `student-side-view/student-onboarding/student-onboarding-profile.tsx` |
| Feature toggle | `settings/-components/OnboardingSettings.tsx` |

Admin forms render from `GET /step-instances/{id}/fields` (resolved, ordered, with field type/config), **not** from the generic feature-fields catalog.

**Learner app** (`/profile/onboarding`)

| Component | Purpose |
|---|---|
| `onboarding-progress-list.tsx` | Steps of each instance with status and "your turn / waiting" |
| `onboarding-step-form.tsx` | Renders fields by type, Save and Submit |
| `onboarding-details-card.tsx`, `submitted-form-dialog.tsx` | Read-only "what I submitted" after the fact |

---

## 10. API reference

Base: `/admin-core-service`

**Flows** — `/onboarding/flows`

| Method | Path | Access |
|---|---|---|
| POST | `/onboarding/flows?instituteId=` | Admin |
| GET | `/onboarding/flows?instituteId=&status=` | Staff (filtered to flows with a grant) |
| GET | `/onboarding/flows/{flowId}` | Staff with grant |
| PUT | `/onboarding/flows/{flowId}` | Admin |
| DELETE | `/onboarding/flows/{flowId}` (archive) | Admin |

**Steps** — `/onboarding/flows/{flowId}/steps`

| Method | Path | Access |
|---|---|---|
| POST | `/` | Admin |
| GET | `/` | Staff with grant |
| PUT | `/{stepId}` | Admin |
| DELETE | `/{stepId}` (archive) | Admin |
| PUT | `/reorder` `{ steps: [{step_id, order}] }` | Admin |
| GET / POST | `/{stepId}/workflow-triggers` | Admin |

**Instances** — `/onboarding/instances`

| Method | Path | Access |
|---|---|---|
| POST | `/?instituteId=` `{ flow_id, subject_user_id }` | Grant in flow |
| GET | `/{instanceId}` | Grant in flow |
| GET | `/?subjectUserId=&instituteId=` and `/side-view` | Grant in institute |
| GET | `/dashboard?instituteId=&flowId=&status=&pageNo=&pageSize=` | Grant in institute |
| GET | `/dashboard/status-counts?instituteId=&flowId=` | Grant in institute |

**Step instances** — `/onboarding/step-instances`

| Method | Path |
|---|---|
| POST | `/{id}/complete` `{ payload }` |
| POST | `/{id}/save` `{ payload }` |
| POST | `/{id}/skip` `{ reason }` — optional steps only |
| GET | `/{id}/fields` — resolved for caller's role |
| GET | `/{id}/submitted-values` — filtered to fields the role can view |

**Learner** — `/learner/onboarding`

| Method | Path |
|---|---|
| GET | `/instances?instituteId=` — own + linked children's |
| GET | `/step-instances/{id}` |
| GET | `/step-instances/{id}/fields` |
| GET | `/instances/{instanceId}/submitted-steps` |
| POST | `/step-instances/{id}/submit` |
| POST | `/step-instances/{id}/save` |

---

## 11. Gotchas

1. **`fields_config` is the source of truth** for order, mandatory, hidden and role access. The `/common/custom-fields/feature-fields?type=ONBOARDING_STEP` catalog only supplies name/type/config; anything that hydrates a step from it alone and saves will wipe the real config.
2. **snake_case only** in `fields_config` / `role_access`. camelCase parses to nothing, silently.
3. **Field "on the step but not on the form"** = mapping ACTIVE but missing from `fields_config`. Fixed going forward by soft-deleting removed mappings and union-on-hydrate in the builder; copy scripts must take the union too.
4. **`custom_fields.field_type` casing varies** (`DROPDOWN` vs `dropdown`) — renderers lower-case before switching.
5. **Credentials are email only** — a parent-resolved child with only a mobile number gets no credentials.
6. **Steps completed with no fields rendered keep no answers** — fixing the config later does not backfill.
7. **Copying a flow between institutes**: course pools (`package_session_ids`) and step workflow triggers don't carry over and must be re-set.
8. **`completed_by_role`** may hold any institute role name (up to 64 chars), not just ADMIN/STUDENT/PARENT/SYSTEM; auto-completes stamp user `SYSTEM_AUTO` with role ADMIN.
9. Instance statuses `ABANDONED` / `CANCELLED` exist in the enum but nothing sets them yet.
