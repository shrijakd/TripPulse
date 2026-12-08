# ADR 0015: Kubernetes deployment: one Helm chart for the six services, platform pieces brought in

- Status: Accepted
- Date: 2026-12-08

## Context

Docker Compose runs the whole system on one machine for the demo. A real deployment needs several
replicas per service, rolling updates without dropped work, the Kafka Streams state kept across
restarts, secrets kept out of configuration, and the metrics, rules and dashboards from ADR 0013
wired into the cluster's monitoring.

## Decisions

**1. One chart, `deploy/helm/trippulse`, for the six TripPulse services only.** Kafka, Schema
Registry, PostgreSQL, Redis and the observability stack are platform services with their own
operators and charts (for example Strimzi, CloudNativePG, the Bitnami Redis chart,
kube-prometheus-stack, Tempo). The chart takes their addresses as values. Bundling them would tie
every upgrade of TripPulse to an upgrade of its data stores, and nobody runs production Kafka from an
application's chart.

The services are entries in one `services:` map, rendered by shared templates (`workloads.yaml`,
`services.yaml`, `autoscaling.yaml`, `pdb.yaml`, `networkpolicy.yaml`). They all expose 8080, use
the same probes and the same security settings, so one template beats six copies. Each service
states only what differs: replicas, resources, autoscaling, disruption budget, and extra settings.

**2. The impact engine is a StatefulSet; everything else is a Deployment.** Kafka Streams keeps its
RocksDB stores on disk. With a volume per pod (`volumeClaimTemplates`), a restarted pod gets its
state back and only replays the changelog tail; with an `emptyDir` it would rebuild every store from
the beginning on each restart. `STANDBY_REPLICAS=1` keeps a warm copy of each store on another pod,
so a failover does not wait for a rebuild either. Pods start in parallel, because Streams rebalances
as members join anyway. The schema caps the engine at 12 replicas (one per input partition) and
disallows an autoscaler: adding a Streams member moves state around, which should be a deliberate
step.

The stateless services roll one extra pod at a time (`maxSurge: 1`, `maxUnavailable: 0`), have
disruption budgets, and can autoscale on CPU. The autoscaler keeps capacity for 5 minutes after a
peak, because storms come in waves.

**3. Graceful shutdown in the right order.** A `preStop` sleep of 5 s lets the endpoints controller
take the pod out of the Service before Spring starts its graceful shutdown: in-flight HTTP requests
finish, Kafka consumers commit and leave the group, the outbox relay stops after its current batch.
The termination grace period (45 s) covers both.

**4. Secrets are references, never values.** The chart reads every secret from a Kubernetes Secret
that the operator creates (or an external-secrets controller syncs): the database passwords (one
key per service, so each service has its own database user), the dashboard users, the dashboard's
RSA signing key, and the LLM API key. The rendering fails with a clear message when:

- the dashboard runs more than one replica without a shared signing key, because each replica would
  then issue tokens with its own key and the other services would reject half of them;
- an LLM provider is chosen without a key secret.

**5. Hardened pods by default.** Every container runs as user 10001 (the image's own user, set in the
Dockerfile), has a read-only root filesystem with an `emptyDir` for `/tmp`, drops all capabilities,
uses the runtime's seccomp profile, and gets no service account token (no service calls the
Kubernetes API).

**6. Network policies close the open internal endpoints.** ADR 0012 left the service-to-service and
webhook endpoints open on the private network. With `networkPolicy.enabled`, each service accepts
traffic only from pods of the same release and from the monitoring namespace; the dashboard and the
ingestion service also accept the ingress controller. The ingress exposes only `/api/v1/feeds`
(partner webhooks) and the dashboard. Client-credentials tokens or mTLS between services (for example
from a service mesh) remain the next step.

**7. Monitoring is opt-in and reuses the local files.** With the Prometheus Operator present, the
chart creates a ServiceMonitor (relabelled to `job="trippulse"` so the rules and dashboards work
unchanged; the impact engine's headless Service is excluded, otherwise its pods would be scraped
twice), a PrometheusRule from the same rule files as the local stack, and the Grafana dashboards as
config maps for Grafana's sidecar. Traces go to whatever OTLP endpoint is configured, sampled at 10 %.

**8. Tested in CI without a cluster.** `helm lint --strict` with the defaults and with production-like
values (`ci/production-values.yaml`), 32 helm-unittest cases (`tests/`), and kubeconform in strict
mode against the Kubernetes 1.31 and Prometheus Operator schemas. A JSON schema
(`values.schema.json`) rejects unknown keys and impossible settings at install time.

## Consequences

- `helm install` needs the platform services and the Secrets first; the README lists the commands,
  and `NOTES.txt` tells the installer how to check the result.
- The chart has not been run against a live cluster in this project; the render checks catch schema
  and wiring mistakes, not runtime ones. `helm test` (a pod that checks every service's readiness and
  the dashboard's key set) is the first thing to run after an install.
- Images are expected in a registry (`image.registry`); CI builds them but does not push.
