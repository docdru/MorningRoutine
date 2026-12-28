# Installing the server

It runs like Kids Media: one container that only listens on localhost, behind the host's nginx.

1. On the server, from a checkout of this repository: `sudo ./deploy/install.sh`. The first run writes
   `/opt/morningroutine/.env` with a random admin password and stops.
2. Set `PUBLIC_URL` and `TZ` in that file (and `MR_PORT` if 8081 is taken), then run the script again.
3. Include `/etc/nginx/snippets/morningroutine.conf` in a server block with its own name and certificate, and
   reload nginx.
4. Open the address, sign in as `admin` with the password from `.env`, and add a child.

**Devices:** *Devices → Show a code* gives a code for the tablet app or the watch's bridge app. They need the
address and the code once. Removing a device there ends its access at once.

**Single sign-on:** as in Kids Media (its `deploy/README.md` shows the Authelia client), with the client id
`morningroutine` and the redirect URI `PUBLIC_URL/api/admin/oidc/callback`.

**Update:** `cd /opt/morningroutine && sudo docker compose pull && sudo docker compose up -d`.

**Backup:** everything is in `/opt/morningroutine/data`. A copy while the server runs:
`sudo sqlite3 /opt/morningroutine/data/morningroutine.db ".backup '/path/to/backup.db'"`.
