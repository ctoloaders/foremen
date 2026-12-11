# Foremen PROD — https://app.foremen.eu

Prod runs on the existing dev VM (`foremen-dev`, e2-medium, static IP `34.116.142.204`) as a second
compose project. The only new cloud resources are the prod media bucket and the `foremen-prod-*`
secrets.

| | Dev | Prod |
|---|---|---|
| Domain | dev.foremen.eu | app.foremen.eu |
| Compose project / dir | `foremen` / `/opt/foremen` | `foremen-prod` / `/opt/foremen-prod` |
| Spring profile | `docker` | `prod` (`application-prod.yml`) |
| Database | `foremen` (role `foremen`) | `foremen_prod` (role `foremen_prod`, no access to `foremen`) in the same Postgres container |
| Liquibase | all changesets | `--contexts=prod`: skips the legacy `work_material_consumptions` seeds (069, 071, 072a, 074, 117, 123) |
| Redis | own container | own container |
| Media bucket | `foremen-dev-media-42938` | `foremen-prod-media-42938` (+ `backups/`) |
| Backend memory | 1 GB cap | 1.6 GB cap |
| Images | `:dev`, deployed on every push to `main` | `:vX.Y.Z` + `:prod`, deployed on a release tag |
| Webhooks (Telegram, Twilio, SendGrid) | none | registered here |
| Fintable | off (sandbox later) | live token |
| TLS | the one Caddy container (`infra/dev/Caddyfile`) serves both | |

Request path: Caddy (:443) → `172.17.0.1:3001` → prod nginx → `backend:8080` inside the
`foremen-prod` network. The prod backend and Liquibase reach Postgres at `172.17.0.1:5432` (the dev
compose publishes it on the docker bridge only, so it is not reachable from outside).

## Files

| File | Where it runs |
|---|---|
| `docker-compose.prod.yml` | VM, `/opt/foremen-prod` |
| `write-env.sh` | VM: builds `/opt/foremen-prod/.env` from Secret Manager (boot + every deploy) |
| `deploy-prod-service.sh` | VM: called by Cloud Build; creates the db/role if missing, backs up, migrates, deploys, rolls back if unhealthy |
| `backup-prod.sh` | VM: daily 02:30 UTC via `foremen-prod-backup.timer` |
| `10-bootstrap.sh` | workstation: one-time preparation (idempotent) |
| `../../cloudbuild.backend.prod.yaml`, `foremen-frontend/cloudbuild.frontend.prod.yaml` | Cloud Build |
| `../dev/terraform/cloudbuild.tf` | triggers `foremen-backend-prod-deploy`, `foremen-frontend-prod-deploy` |

## DNS

| Name | Type | Value | TTL |
|---|---|---|---|
| `app.foremen.eu` | A | `34.116.142.204` | 300 |

If the zone has CAA records, `letsencrypt.org` must be allowed.

## First deployment

1. Commit and push these changes to `main` in both repos. The tagged commit must contain the
   `cloudbuild.*.prod.yaml` files.
2. Prepare the VM and cloud resources:
   ```bash
   cd infra/prod
   ADMIN_EMAIL=info@foremen.eu ./10-bootstrap.sh secrets
   ./10-bootstrap.sh bucket
   ./10-bootstrap.sh stage
   ./10-bootstrap.sh dev       # dev downtime: a few seconds (postgres recreate) + dev backend restart
   ./10-bootstrap.sh caddy     # no downtime
   ./10-bootstrap.sh startup   # swap, backup timer; prod waits for images
   ```
3. Create the triggers (the plan also refreshes the VM's startup-script metadata in place, no reboot):
   ```bash
   cd infra/dev/terraform
   export GOOGLE_OAUTH_ACCESS_TOKEN="$(gcloud auth print-access-token)"
   terraform plan && terraform apply
   ```
4. Release the backend first. Wait for the build to succeed: Liquibase runs, and the first ADMIN is created.
   ```bash
   git tag v1.0.0 && git push origin v1.0.0            # in ctoloaders/foremen
   ```
5. Then the frontend:
   ```bash
   git tag v1.0.0 && git push origin v1.0.0            # in ctoloaders/foremen-frontend
   ```
6. Log in at https://app.foremen.eu as the prod admin. The password is
   `gcloud secrets versions access latest --secret=foremen-prod-admin-password`. Note that the
   backend re-applies it on every start, so change the secret, not the UI password.

## External consoles (manual)

| Service | Change |
|---|---|
| Google OAuth client (`foremen-dev-google-oauth-client`) | Authorised JavaScript origin `https://app.foremen.eu` |
| loaders-bot | off in prod for now (frontend built without the site key). To enable: allow `app.foremen.eu` for the key, restore the secret in `cloudbuild.frontend.prod.yaml` and `FOREMEN_BOT_SITE_KEY` in `write-env.sh` |
| Fintable | add `app.foremen.eu` to the token's Return hosts |
| Twilio WhatsApp sender | inbound webhook `https://app.foremen.eu/api/public/twilio/whatsapp` |
| Twilio status callbacks | sent per message by the prod backend (`…/api/public/twilio/status`); nothing to set in the console |
| SendGrid Event Webhook | URL `https://app.foremen.eu/api/public/sendgrid/events` (same signing key) |
| Telegram | nothing: the prod backend calls `setWebhook` on start (`…/api/public/telegram/webhook`) |
| Google Workspace SMTP relay | nothing: same VM IP as dev |

## Releases and rollback

- Release: push a `vX.Y.Z` tag to the repo you want to ship. Backend and frontend are tagged independently.
- Roll back to the previous version: re-run the prod trigger on the previous tag in Cloud Build. Or, on the VM:
  `/opt/foremen-prod/deploy-prod-service.sh backend v1.0.0`. Migrations are forward-only. Restore the
  pre-deploy dump if a schema change has to be undone.
- A deploy that does not become healthy is rolled back to the previous image automatically.

## Backups and restore

- A pre-deploy dump before every backend deploy goes to `/opt/foremen-prod/backups/predeploy-*.dump`. The last 5 are kept.
- A daily dump goes to `gs://foremen-prod-media-42938/backups/`. Objects there are deleted after 30 days, and the last 7 are also kept on the VM.
- Restore: see the header of `backup-prod.sh`.

## Operations

```bash
gcloud compute ssh foremen-dev --zone europe-central2-a --tunnel-through-iap
cd /opt/foremen-prod
sudo docker compose -f docker-compose.prod.yml --env-file .env ps
sudo docker compose -f docker-compose.prod.yml --env-file .env logs -f backend
sudo ./write-env.sh && sudo docker compose -f docker-compose.prod.yml --env-file .env up -d   # after a secret rotation
```
