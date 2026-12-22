# Android entry points

## Transfer entry points

| Entry point | What authorizes the run |
| --- | --- |
| Tasks → Start Task | The user reviews a snapshot, then chooses Start transfer. [Worker checks](architecture-migration.md#trace-a-saved-task) reject stale approval. |
| Pinned shortcut or external START_TASK | Existing automation queues the saved task ID without the review dialog. |
| Trigger or follow-up | A scheduled or chained request uses the saved task. Changes to the parent’s follow-up IDs invalidate its pending manual approval. |
| Android share target | Shared uploads use separate staging and worker logic. They do not receive a saved-task approval. |

The launcher, pinned task shortcut and share target receive external intents.
The task shortcut keeps its original action and numeric task ID. SyncService remains
exported for existing automation clients using START_TASK. Anyone able to invoke
that interface can request a saved task. Restricting it to a new permission would
break those clients and requires a migration policy.

## Storage and grants

The system DocumentsProvider retains MANAGE_DOCUMENTS, the application ID based
authority and existing document IDs. Android manages user-selected grants. The
optional metadata-query grant is limited to a single read URI for the system
documents client. No existing persisted permissions are revoked on upgrade.

FileProvider is private. Its two historical external-cache prefixes and internal
report directory remain readable via individual URI grants. Alarm delivery,
restart and update actions use internal explicit intents. Only the boot receiver
needs the system boot broadcast. Backup exclusions apply to Android automatic
backup and transfer. Manual ZIP and rclone configuration import remain independent.
