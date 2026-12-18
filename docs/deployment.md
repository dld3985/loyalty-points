# Running and deploying

The local Docker Compose stack is the only deployment there is. Starting it is one
command: [README](../README.md#quick-start).

## What the start command does

1. Checks that Docker and Compose v2 are present and that Docker is running.
2. Creates `./secrets` with random passwords and a log key, once. Existing files are kept.
3. Builds the image with JDK 21 inside Docker, whatever JDK the machine has or lacks.
4. Starts PostgreSQL, applies the schema migrations as a one-shot job, records the sample
   customers as another, then starts the service, the TLS proxy and the Swagger UI page,
   and waits until all are healthy.
5. Prints the addresses, and opens the page unless told not to.

By hand, the same is `scripts/init-local-secrets` once and then
`docker compose up --build -d --wait`. The difference: a hand-typed `up --build` replaces
the service container every time, even when nothing changed, because Docker attaches a
fresh build record to the image. The start command switches that record off. Either way the
data is kept.

The first run downloads base images and libraries, so its length depends on the connection;
it was not timed from an empty cache. A repeat start with nothing changed took about 10
seconds here, and one that rebuilt the image after a change about 25.

## What is running

| Container | Role | Reachable from the machine |
|---|---|---|
| `db` | PostgreSQL 17, data in a named volume | No: internal network, no published port |
| `migrate` | Applies migrations as the schema owner, then exits | No |
| `seed` | Records the five sample customers through the service's own operations, then exits. Changes nothing if they are already there | No |
| `app` | The service, as a least-privilege database role | `127.0.0.1:18080` |
| `proxy` | Caddy: TLS for the API, and the Swagger UI page with the API on one origin | `127.0.0.1:18443`, `127.0.0.1:18081` |
| `docs` | Swagger UI | Only through the proxy |

Every published port binds to 127.0.0.1. Nothing is reachable from another machine.

## Deploying somewhere else

Not done, and not tested. What a deployment would need, from what the Compose stack does:

- The image (`docker build -t loyalty-points .`). It runs as an unprivileged user on a
  read-only filesystem, exposes 8080, and has liveness and readiness endpoints under
  `/actuator/health`.
- PostgreSQL 17 with the two roles that
  [deploy/postgres/init/01-roles.sh](../deploy/postgres/init/01-roles.sh) creates.
- The image run once with `--spring.profiles.active=migrate` and the schema owner's
  password, to completion, before the service starts or is upgraded.
- The service with `LOYALTY_DB_URL` and its two secrets; see
  [Configuration and secrets](configuration.md).
- Not the `seed` job, and neither demonstration setting: sample customers and the customer
  list are for a stack like this one. Both are off unless switched on.
- Everything under [Limitations](limitations.md) and the release blockers in
  [security.md](security.md) dealt with first: above all, authentication.
