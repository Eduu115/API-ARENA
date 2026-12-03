# Runbook: change the subnet of a Compose network

**Host:** production API Arena (`/home/dudu/apps/API-ARENA`)  
**Never:** `docker compose down -v`, `volume prune`, or delete Postgres/Mongo volumes.  
**Downtime:** all of API Arena, ~2-3 min while the JVMs start.

## Why this is manual

When a network's subnet (or `internal` flag) changes, `docker compose up` has to delete the network and create it again. It cannot delete a network that still has something attached, and nginx-proxy joins `api-arena_apiarena-network` from another project. On 2026-12-03 a deploy tried it anyway: it failed half-way and left every container without a network (502 for ~3 min).

Since then, `deploy/check-networks.sh` runs before build and up and stops the deploy, with nothing touched, when a network would have to be recreated. The deploy cannot do the migration itself because nginx-proxy belongs to another stack.

## Order

1. Open the PR with the new subnet. **Do not merge it yet.**
2. At a quiet moment, on the server, migrate by hand with the PR's compose. Either use the PR branch, or put the `networks:` block in a temporary override file and pass it with `-f`. Remember that an explicit `-f` stops Compose from loading `docker-compose.override.yml` on its own.
3. **Merge right after.** The deploy then finds the network already matching and goes through.

If the PR gets merged first, the deploy stops at "comprobando las redes" and nothing changes. Do step 2 with `main`, then re-run the workflow (`workflow_dispatch`) or `./deploy/deploy.sh --no-pull`.

## Migration

```bash
cd /home/dudu/apps/API-ARENA
docker network disconnect api-arena_apiarena-network nginx-proxy
docker compose down                 # NO -v: volumes stay
docker compose up -d
docker network connect api-arena_apiarena-network nginx-proxy
docker network inspect api-arena_apiarena-network -f '{{range .IPAM.Config}}{{.Subnet}}{{end}} {{len .Containers}}'
```

Containers that are not in the compose file any more (orphans) and are still attached also block the delete. Stop them first.

## Smoke

- `docker compose ps`: everything healthy.
- `curl -s -o /dev/null -w '%{http_code}' https://apiarena.net` returns 200.
- `./deploy/check-networks.sh` prints `ok` for every network.
