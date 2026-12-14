# Operations notes: Google Drive project import (FOR-05-04b)

## Docker stack (local, CI)

`docker compose up` runs the import against a stub Drive and a stub AI client. No Google calls, no credentials.

| Setting | Value in compose | Meaning |
|---|---|---|
| `FOREMEN_GDRIVE_IMPORT_ENABLED` | `true` | Needed so the UI option works. `/api/gdrive/files` answers instead of `notConfigured`. |
| `FOREMEN_GDRIVE_IMPORT_DRIVE_STUB` | `true` | `StubDriveClient` serves the workbooks (ids `stub-<file name without .xlsx>`). |
| `FOREMEN_GDRIVE_IMPORT_AI_STUB` | `true` | Stub AI re-parse client. |
| `FOREMEN_GDRIVE_IMPORT_DRIVE_STUB_PATTERN` | `file:/gdrive-stub/*.xlsx` (docker profile) | Where the stub reads workbooks from. |

Sample workbooks: compose mounts `./docs` read-only at `/gdrive-stub`, so the real sample files in `docs/*.xlsx` are listed by the stub. They stay out of git (`*.xlsx` is ignored). To use another folder, set `GDRIVE_STUB_DIR=/path/to/folder` before `docker compose up`.

The backend image installs `python3` and `python3-openpyxl` (runtime stage of `foremen-backend/Dockerfile`); the parsers run with `python3`.

## Real Drive (dev, production)

1. In the GCP project that owns the service account, enable the **Google Drive API** (APIs & Services, Library, "Google Drive API", Enable; or `gcloud services enable drive.googleapis.com --project <PROJECT_ID>`). Without it Drive calls fail with `accessNotConfigured` and the UI shows the Drive error.
2. Use the service account's e-mail (shown in the file browser empty state and returned by `GET /api/gdrive/files`).
3. In Google Drive, share the folder (or the single workbook) with that e-mail as **Viewer**. The client uses a read-only scope, so Viewer is enough. A shared drive needs the account added as a member. A file the account cannot see is reported as `error.gdrive.notFound` or `forbidden`.
4. Configure the backend (values from the secret store, never in git):
   - `FOREMEN_GDRIVE_IMPORT_ENABLED=true`
   - `FOREMEN_GDRIVE_IMPORT_DRIVE_STUB=false`, `FOREMEN_GDRIVE_IMPORT_AI_STUB=false`
   - `FOREMEN_GDRIVE_IMPORT_CREDENTIALS_PATH` (service-account key file) or `FOREMEN_GDRIVE_IMPORT_CREDENTIALS_LOCATION=application-default` on GCP.
5. The AI re-parse fallback uses the Gemini model and instruction from the AI settings screen (`/settings/ai`, feature `GDRIVE_IMPORT_REPARSE`). Its credentials follow the other AI features.

## Checks

- `GET /api/gdrive/files` answers 200 with `serviceAccountEmail` when configured, `503 error.gdrive.notConfigured` when `ENABLED=false` and no stub.
- Stub: the list shows the `.xlsx` files of the mounted folder. An empty list means the folder is empty or not mounted.
