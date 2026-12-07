# Production deploy (single Ubuntu VM)

Stack (`infra/compose.prod.yml`): `postgres` (16, private), `backend` (Spring Boot, private), `caddy` (TLS, static web,
API reverse proxy). Object storage is **Cloudflare R2**, outside the VM. Only ports 80/443 are published.

```
browser / Android --https--> caddy --+--> {APP_DOMAIN}  static web build (SPA fallback)
                                     +--> {API_DOMAIN}  reverse proxy -> backend:8080 -> postgres:5432
                                                                        \-> Clerk, R2 (outbound)
```

## URL layout: API on its own host

The API lives on `https://{API_DOMAIN}` (for example `api.example.com`), the web app on `https://{APP_DOMAIN}`.
A `/api` prefix on one host was rejected: the backend has no path prefix, the generated clients address operations by
absolute path (`/me`, `/platform/gyms`), and Retrofit discards a path in the base URL for such paths, so the Android
app would call `https://host/me`. Consequences:

- The web bundle is built with `VITE_API_BASE_URL=https://{API_DOMAIN}` (compose does it from `API_DOMAIN`).
- The browser calls the API cross-origin, so `CLERK_ALLOWED_PARTIES` **must contain `https://{APP_DOMAIN}`**: the same
  list drives the backend CORS allow-list and the token `azp` check.
- Android release builds use `-PapiBaseUrl=https://{API_DOMAIN}/` (trailing slash required).

## 1. Prepare the VM

DNS: `A` records for `{APP_DOMAIN}` and `{API_DOMAIN}` pointing at the VM (and `AAAA` if it has IPv6). Caddy obtains
and renews the certificates by itself once both resolve; ports 80 and 443 must be reachable from the internet.

Docker Engine and the compose plugin (official repository):

```bash
sudo apt-get update && sudo apt-get install -y ca-certificates curl git
sudo install -m 0755 -d /etc/apt/keyrings
sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "$VERSION_CODENAME") stable" \
  | sudo tee /etc/apt/sources.list.d/docker.list > /dev/null
sudo apt-get update && sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
docker compose version
```

Firewall: only 22 (or none, see Tailscale), 80, 443 (TCP) and 443 (UDP, HTTP/3).

```bash
sudo ufw default deny incoming && sudo ufw default allow outgoing
sudo ufw allow 80/tcp && sudo ufw allow 443/tcp && sudo ufw allow 443/udp
sudo ufw allow OpenSSH   # skip when SSH goes through Tailscale only
sudo ufw enable
```

Docker publishes ports through its own iptables rules, which bypass ufw. That is why the compose file publishes only
Caddy's ports and keeps `postgres` and `backend` on the internal network: never add `ports:` to them.

Optional, recommended: administer the VM over Tailscale and close public SSH.

```bash
curl -fsSL https://tailscale.com/install.sh | sh && sudo tailscale up --ssh
sudo ufw delete allow OpenSSH   # once you reach the VM through the tailnet
```

## 2. Configuration

```bash
git clone <repository> gym-app && cd gym-app
cp infra/.env.example infra/.env.prod && chmod 600 infra/.env.prod   # then edit; never commit it
```

`infra/.env.example` is the starting point and may not list everything: `infra/.env.prod` must define **every
variable marked "yes" below**, whether or not the template has it. Compose refuses to start when a required one is
unset or empty, but it accepts any non-empty value, so **every `change-me...` placeholder inherited from the template
must be replaced** by a real value.

Generate secrets (passwords, the superuser and owner credentials, `DB_APP_PASSWORD`) with:

```bash
openssl rand -hex 32
```

Secrets must use only `[A-Za-z0-9_-]`, which hex satisfies. Compose interpolates the env file, so a `$` (expanded as
a variable) or a `#` (starts a comment) inside a value is silently mangled, and quotes or backslashes are fragile.
This applies to `POSTGRES_SUPERUSER_PASSWORD`, `DB_OWNER_PASSWORD` and `DB_APP_PASSWORD`; provider-issued values
(Clerk and R2 keys) are plain alphanumerics already.

| Variable | Required | Purpose |
|----------|----------|---------|
| `APP_DOMAIN` | yes | Host of the web app, for example `gym.example.com` |
| `API_DOMAIN` | yes | Host of the API, for example `api.example.com` |
| `POSTGRES_DB` | no (`gym`) | Database name |
| `POSTGRES_SUPERUSER_PASSWORD` | yes | Password of the `postgres` bootstrap superuser; only the database container uses it |
| `DB_OWNER_USER` | yes | Migration owner, created by `infra/postgres/init-roles.sh` (LOGIN, CREATEROLE, not superuser); Flyway runs as it |
| `DB_OWNER_PASSWORD` | yes | Its password |
| `DB_APP_PASSWORD` | yes | Password of the runtime role `gym_app` (name fixed by migration V1, not configurable here; subject to row level security). The backend applies it after every migration run (see below) |
| `S3_ENDPOINT` | yes | R2 S3 API endpoint, `https://<account-id>.r2.cloudflarestorage.com` |
| `S3_BUCKET` | yes | R2 bucket name |
| `S3_ACCESS_KEY`, `S3_SECRET_KEY` | yes | R2 API token credentials scoped to that bucket |
| `S3_REGION` | no (`auto`) | `auto` for R2 |
| `CLERK_FRONTEND_API` | yes | Clerk Frontend API URL of the **production** instance, for example `https://clerk.example.com` (token issuer and JWKS base; also whitelisted in the web CSP) |
| `CLERK_ALLOWED_PARTIES` | yes | Comma-separated origins allowed in the token `azp` claim and by CORS: `https://{APP_DOMAIN}` |
| `CLERK_SECRET_KEY` | yes | `sk_live_...` of the production instance (Backend API: user provisioning) |
| `VITE_CLERK_PUBLISHABLE_KEY` | yes | `pk_live_...`, baked into the web bundle at build time (not a secret) |
| `SUPERADMIN_BOOTSTRAP_USERNAME`, `SUPERADMIN_BOOTSTRAP_DISPLAY_NAME` | first run only | Read by the one-off bootstrap command; remove afterwards |

Android build properties (Gradle `-P...` or `~/.gradle/gradle.properties`, never on the VM): `apiBaseUrl`
(`https://{API_DOMAIN}/`), `clerkPublishableKey` (`pk_live_...`), `posthogApiKey`, `posthogHost` (default
`https://us.i.posthog.com`). See `android/README.md`.

### The `gym_app` password

Migration V1 creates `gym_app` without a password and no migration carries a secret. After every migration run the
backend sets the role's password from `DB_APP_PASSWORD` (the value it connects with), as a SCRAM-SHA-256 verifier:
the plaintext never reaches the server's statement log and nothing is written to the migration history or the
application log. It is idempotent, so **rotating the password is: change `DB_APP_PASSWORD`, then restart the
backend**. If `gym_app` was created by someone else (the migration owner cannot administer it) the backend logs a
warning and leaves its password alone.

## 3. First run

```bash
docker compose --env-file infra/.env.prod -f infra/compose.prod.yml up -d --build
docker compose --env-file infra/.env.prod -f infra/compose.prod.yml ps        # all services healthy
docker compose --env-file infra/.env.prod -f infra/compose.prod.yml logs backend | grep -i "Provisioned the login password"
```

Startup order is enforced by health checks: `postgres` healthy, then `backend` (it migrates the database as the
owner, sets the `gym_app` password, then serves; healthy when `/actuator/health` answers `UP`), then `caddy`. The
first start of the `postgres-data` volume runs `init-roles.sh`; changing `DB_OWNER_*` later does not re-run it.

Create the first superadmin once (prints the initial password to stdout, once; sign in as `platform_<username>`):

```bash
docker compose --env-file infra/.env.prod -f infra/compose.prod.yml run --rm --no-deps backend --bootstrap-superadmin
```

Set `SUPERADMIN_BOOTSTRAP_USERNAME` and `SUPERADMIN_BOOTSTRAP_DISPLAY_NAME` in `infra/.env.prod` for that command
only. Exit code 0 means created or already there; 2 means an earlier run is unsettled, retry later. Then remove both
variables and clear your terminal history of the password.

Checks: `curl -I https://{APP_DOMAIN}` (200, HSTS, CSP), `curl https://{API_DOMAIN}/me` (401 problem JSON), and
`curl -i https://{API_DOMAIN}/actuator/health` (404: the health endpoint is internal to the VM).

## 4. Clerk production instance

Create the production instance (not a copy of the development one: users do not carry over) and, in the dashboard:

- **Domains**: add the production domain and create the DNS records Clerk lists (Frontend API CNAME such as
  `clerk.<domain>`, account portal, mail). `CLERK_FRONTEND_API` is the resulting `https://clerk.<domain>`.
- **API keys**: `pk_live_...` goes to `VITE_CLERK_PUBLISHABLE_KEY` and the Android `clerkPublishableKey` (release builds
  refuse `pk_test_`); `sk_live_...` goes to `CLERK_SECRET_KEY`.
- **User & authentication**: username + password only. Turn off email, phone, social connections, passkeys and every
  MFA method: accounts are created by gym admins without an email.
- **Client Trust / new-device verification: OFF.** It would demand an email or phone code that these users cannot
  receive, locking them out on every new device.
- **Allowed parties**: `CLERK_ALLOWED_PARTIES=https://{APP_DOMAIN}`. A token without an `azp` claim (Clerk omits it for some
  token types, possibly native clients) passes; one that carries it must be in the list. If Android sign-ins fail with
  an `azp` error on the production instance, add the origin named in the error.
- **Sessions**: keep the defaults; the backend validates issuer, signature, expiry and `azp` itself.

### Username length (Clerk username rules)

The login username is `{gymCode}_{username}` for gym users and `platform_{username}` for the superadmin. From the code:

| Part | Rule (source) | Length |
|------|---------------|--------|
| gym code | `^[a-z0-9]{3,20}$` (`GymCode.kt`, `gym_code_format` in V1); `platform` is reserved | 3-20 |
| username | `^[a-z0-9.]{3,30}$` (`Username.kt`) | 3-30 |
| `_` separator | | 1 |
| **gym user login** | | **7 to 51** |
| `platform_` + username | | 12 to 39 |

The longest login is **51** characters (20 + 1 + 30). The "up to 47" in `design.md` and task 19.1 was an
approximation that is lower than the real maximum. Clerk documents usernames of **4 to 64** characters (from Clerk's
docs as recalled when this was written; the page could not be fetched while writing it, so confirm it in the
dashboard under User & authentication > Username), which comfortably contains 7-51, so no code change is needed.
Two things to confirm on the production instance before launch, because the failure is only visible when a gym admin
creates a user (the backend answers with a provisioning error):

1. The username maximum length shown in the dashboard is **at least 51** and the minimum is **at most 7**.
2. Usernames with a `.` are accepted (the backend allows dots in the username part). If the instance rejects them,
   restrict the username regex to `^[a-z0-9]{3,30}$` in `Username.kt` and the web/Android forms.

Smoke test: onboard a gym with a 20-character code and create a member with a 30-character username.

## 5. Cloudflare R2 bucket

- Create a **private** bucket (no public access, no custom public domain). Media is read and written only through
  signed URLs the backend issues.
- **API token**: Object Read & Write scoped to **this bucket only** (not account-wide). Its access key id and secret
  are `S3_ACCESS_KEY` / `S3_SECRET_KEY`. The backend never creates buckets.
- **CORS** (bucket settings): allow the browser to upload and read directly:

  ```json
  [
    {
      "AllowedOrigins": ["https://{APP_DOMAIN}"],
      "AllowedMethods": ["GET", "PUT", "HEAD"],
      "AllowedHeaders": ["Content-Type"],
      "ExposeHeaders": ["ETag"],
      "MaxAgeSeconds": 3600
    }
  ]
  ```

  The upload is a `PUT` of the file with its `Content-Type`; the Android app uploads through a plain HTTP client and
  needs no CORS.
- **Lifecycle**: add a rule that aborts incomplete multipart uploads after 1 day. The app also deletes announced
  uploads that never completed (`media.cleanup.*`), this covers anything the app cannot see.
- R2 data is not in the database backup: enable bucket versioning or periodic replication if the photos matter.
- The web CSP allows `https://*.r2.cloudflarestorage.com` for images, media and `connect-src`. If you serve R2 through a
  custom domain, add it to the CSP in `infra/Caddyfile`.

## 6. Content-Security-Policy and Clerk

The web CSP lives in `infra/Caddyfile`. It follows Clerk's CSP guidance as recalled when writing (not fetched): Clerk JS
loads from the Frontend API host (`script-src`, `connect-src`), Cloudflare Turnstile (`challenges.cloudflare.com`) may
load a script and a frame, avatars come from `img.clerk.com`, `worker-src blob:` is needed by Clerk JS and
`style-src 'unsafe-inline'` by its components, and `clerk-telemetry.com` receives usage telemetry. If the browser
console reports a CSP violation after switching the Clerk instance, check it against Clerk's current "CSP headers"
guide and adjust the single `Content-Security-Policy` line. The API host serves JSON only and gets
`default-src 'none'`.

## 7. Backups

The database is the only state on the VM (plus the Caddy certificates in the `caddy-data` volume, which can be
re-issued). One backup script serves the daily cron and the pre-upgrade backup. It writes to a temporary file, checks
that it is not empty, moves it into place and only then prunes dumps older than 14 days (`pre-upgrade-*` dumps are
never pruned). It uses `$POSTGRES_DB` from the database container, so it follows a non-default database name.

```bash
sudo install -d -m 700 /var/backups/gym
sudo tee /usr/local/sbin/gym-backup > /dev/null <<'SCRIPT'
#!/bin/bash
# Usage: gym-backup [prefix]   (default prefix: gym). Run as root.
set -euo pipefail
repo=/srv/gym-app            # adjust: path of the clone
dir=/var/backups/gym
name="${1:-gym}-$(date +%F-%H%M).dump"
tmp="$dir/.$name.tmp"
trap 'rm -f "$tmp"' EXIT
cd "$repo"
docker compose --env-file infra/.env.prod -f infra/compose.prod.yml exec -T postgres \
  sh -c 'pg_dump -U postgres -Fc "$POSTGRES_DB"' > "$tmp"
test -s "$tmp"
mv "$tmp" "$dir/$name"
find "$dir" -name 'gym-*.dump' -mtime +14 -delete
SCRIPT
sudo chmod 750 /usr/local/sbin/gym-backup
echo '15 3 * * * root /usr/local/sbin/gym-backup' | sudo tee /etc/cron.d/gym-backup > /dev/null
```

A failed or empty dump makes the script exit non-zero (cron mails it if mail is configured; check
`sudo /usr/local/sbin/gym-backup && ls -l /var/backups/gym` once by hand). Copy the dumps off the VM (for example
`rclone` to another R2 bucket) and test a restore regularly.

**Restore** into a fresh `postgres-data` volume (`up -d postgres` only; `init-roles.sh` creates the owner and the
database). A dump holds neither roles nor the `gym_app` role that V1 created, so create it first, then restore as the
superuser acting as the owner, so every object belongs to `gym_owner` (Flyway needs that, a restore that leaves
objects owned by `postgres` makes the next migration fail with "must be owner"):

```bash
c="docker compose --env-file infra/.env.prod -f infra/compose.prod.yml"
$c up -d postgres
$c exec -T postgres sh -c 'psql -U postgres -d "$POSTGRES_DB" -c "create role gym_app login nosuperuser nocreatedb nocreaterole noinherit nobypassrls"'
sudo cat /var/backups/gym/gym-YYYY-MM-DD-HHMM.dump | $c exec -T postgres \
  sh -c 'pg_restore -U postgres -d "$POSTGRES_DB" --role="$DB_OWNER_USER" --no-owner --exit-on-error'
$c up -d    # the backend sets the gym_app password again on start
```

`--role` runs the restore as `gym_owner` (ownership), `--no-owner` skips the dump's `ALTER OWNER`; the grants to
`gym_app` and the default privileges come back from the dump. The backend's `gym_app` password is set at start (the
role was just created without one); `gym_owner` itself comes from `init-roles.sh`. Run the restore on a spare VM or
volume first to prove the dumps work.

## 8. Upgrades and rollback

Upgrade. The backup runs first and the `&&` aborts the upgrade if it fails:

```bash
cd gym-app && git fetch --tags && git checkout <release-tag>
# migrations are forward-only: back up first, upgrade only if the backup succeeded
sudo /usr/local/sbin/gym-backup pre-upgrade \
  && docker compose --env-file infra/.env.prod -f infra/compose.prod.yml up -d --build \
  && docker compose --env-file infra/.env.prod -f infra/compose.prod.yml ps
```

Rollback:

- **No migration in the release**: `git checkout <previous-tag>` and run the same `up -d --build`.
- **The release added migrations**: Flyway does not undo them. Stop the backend, restore the `pre-upgrade-*` dump into
  a fresh volume with the restore procedure above, check out the previous tag and start. Anything written since the
  upgrade is lost, so decide quickly and prefer a fix-forward release when the data matters.
- Caddy or compose changes only: revert the file and `up -d`.

Useful: `docker compose ... logs -f backend`, `docker compose ... restart backend`, `docker system df` (prune old images
with `docker image prune` after an upgrade).

## 9. Before launch and hardening backlog

HSTS is sent with `includeSubDomains` (and no `preload`) by both sites. Before launch, check that the apex domain and
every sibling subdomain (including `clerk.`, `accounts.` and any mail or admin host) serve HTTPS correctly: browsers
that saw the header refuse plain HTTP for all of them for a year. Drop `includeSubDomains` in `infra/Caddyfile` if
some cannot.

Hardening backlog (not done in this change):

- Pin base images by digest (`postgres`, `caddy`, `eclipse-temurin`, `node`) and update them deliberately.
- Pin the GitHub Actions used by the workflows, `.github/workflows/e2e.yml` included, to commit SHAs instead of version tags.
- Container hardening: `cap_drop: [ALL]` (adding back only what Caddy needs), `read_only: true` with tmpfs for the
  backend, memory and CPU limits per service, and running Caddy as a non-root user.
