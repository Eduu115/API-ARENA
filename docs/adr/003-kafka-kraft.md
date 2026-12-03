# ADR 003 — Kafka in KRaft mode, without ZooKeeper

**Status:** Accepted
**Date:** 2026-12-03
**Supersedes (in part):** [ADR 001](001-kafka-zookeeper-named-volumes.md) — its named volumes stay, unmounted, for rollback

## Context

The broker ran `confluentinc/cp-kafka:7.5.0` with `cp-zookeeper:7.5.0` (2023 images, out of support). Kafka 4 removed ZooKeeper, so staying meant pinning an unsupported stack, and ZooKeeper cost a second JVM (~95 MB) on a host where RAM is the scarce resource.

The broker is an event bus, not a store: two topics (`apiarena.submissions.completed`, `apiarena.user.activity`), one partition each, and every consumer group (leaderboard, notification, social) had **lag 0** when this was decided. No DLT topic had been created yet.

## Decision

- One `cp-kafka:8.4.1` container in combined mode (`broker,controller`), fixed `CLUSTER_ID`, same listeners and advertised addresses as before (`kafka:29092` inside, `localhost:9092` on the host), so no service config changes.
- A **new** volume `kafka_kraft_data`: a KRaft log dir cannot reuse the ZooKeeper-mode one. Topics are auto-created on first produce, as before.
- `kafka_data`, `zookeeper_data` and `zookeeper_log` stay declared and untouched.

## Verified before merging

On a throwaway network with the exact environment: broker healthy with the existing healthcheck (`/dev/tcp/localhost/29092`); an **older** client (kafka-clients 3.5, from `cp-kafka:7.5.0`) created topics, produced, consumed as a group (lag 0) and auto-created a topic. Services use Spring Boot 3.5 (kafka-clients 3.9), newer than that. Broker idle memory: ~370 MB, vs ~520 MB for Kafka + ZooKeeper.

## Consequences

- Messages still sitting in the old broker at cutover are not carried over. With lag 0 that is none; deploy at a quiet time anyway.
- Consumer groups start fresh on empty topics (nothing to skip or replay).
- `deploy/deploy.sh` runs `docker compose up -d` without `--remove-orphans`, so the old `apiarena-zookeeper` container must be stopped by hand after the deploy (its volumes are kept).
- **Rollback:** revert the commit and redeploy. The old broker comes back on its untouched `kafka_data` / `zookeeper_*` volumes.
