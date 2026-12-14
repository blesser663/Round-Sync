# Android entry points

The launcher, pinned task shortcut and share target receive external intents.
The task shortcut keeps its original action and numeric task ID. SyncService remains
exported for existing automation clients using START_TASK. Anyone able to invoke
that interface can request a saved task. Restricting it to a new permission would
break those clients and requires a migration policy.

The system DocumentsProvider retains MANAGE_DOCUMENTS, the application ID based
authority and existing document IDs. Android manages user-selected grants. The
optional metadata-query grant is limited to a single read URI for the system
documents client. No existing persisted permissions are revoked on upgrade.

FileProvider is private. Its two historical external-cache prefixes and internal
report directory remain readable via individual URI grants. Alarm delivery,
restart and update actions use internal explicit intents. Only the boot receiver
needs the system boot broadcast. Backup exclusions apply to Android automatic
backup and transfer. Manual ZIP and rclone configuration import remain independent.
