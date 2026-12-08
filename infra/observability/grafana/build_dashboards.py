#!/usr/bin/env python3
"""Builds the Grafana dashboards in ./dashboards from code.

    python infra/observability/grafana/build_dashboards.py          # write the JSON
    python infra/observability/grafana/build_dashboards.py --check  # fail if the JSON is stale (CI)

Dashboards as code: a panel is a few lines here instead of a hundred lines of JSON, every query
lives next to its title, and a review shows what changed. Standard library only.
"""
import json
import sys
from pathlib import Path

OUT = Path(__file__).resolve().parent / "dashboards"
PROM = {"type": "prometheus", "uid": "prometheus"}
TEMPO = {"type": "tempo", "uid": "tempo"}
SERVICES = 6


class Grid:
    """Lays panels out left to right, wrapping at Grafana's 24 columns."""

    def __init__(self):
        self.x = self.y = self.row_h = 0
        self.next_id = 1

    def place(self, w, h):
        if self.x + w > 24:
            self.x, self.y, self.row_h = 0, self.y + self.row_h, 0
        pos = {"x": self.x, "y": self.y, "w": w, "h": h}
        self.x += w
        self.row_h = max(self.row_h, h)
        return pos

    def row(self, title):
        if self.x:
            self.x, self.y, self.row_h = 0, self.y + self.row_h, 0
        panel = {"type": "row", "title": title, "collapsed": False, "id": self.id(),
                 "gridPos": {"x": 0, "y": self.y, "w": 24, "h": 1}, "panels": []}
        self.y += 1
        return panel

    def id(self):
        self.next_id += 1
        return self.next_id - 1


def q(expr, legend="", exemplar=False, instant=False):
    return {"datasource": PROM, "expr": expr, "legendFormat": legend or "__auto",
            "exemplar": exemplar, "instant": instant, "range": not instant}


def thresholds(*steps):
    """steps: (value, colour) pairs; the first value is ignored (base)."""
    return {"mode": "absolute",
            "steps": [{"value": None if i == 0 else v, "color": c} for i, (v, c) in enumerate(steps)]}


def timeseries(grid, title, targets, unit="short", w=8, h=8, description="", line_at=None, stack=False,
               decimals=None, max_value=None):
    defaults = {"unit": unit, "custom": {"lineWidth": 1, "fillOpacity": 10, "showPoints": "never",
                                         "stacking": {"mode": "normal" if stack else "none"}}}
    if decimals is not None:
        defaults["decimals"] = decimals
    if max_value is not None:
        defaults["max"] = max_value
    if line_at is not None:
        defaults["thresholds"] = thresholds((None, "transparent"), (line_at, "red"))
        defaults["custom"]["thresholdsStyle"] = {"mode": "line+area"}
    return {"type": "timeseries", "title": title, "description": description, "id": grid.id(),
            "datasource": PROM, "gridPos": grid.place(w, h), "targets": targets,
            "fieldConfig": {"defaults": defaults, "overrides": []},
            "options": {"legend": {"displayMode": "list", "placement": "bottom"},
                        "tooltip": {"mode": "multi", "sort": "desc"}}}


def stat(grid, title, expr, unit="short", steps=None, w=4, h=4, description="", decimals=None):
    defaults = {"unit": unit, "thresholds": thresholds(*(steps or [(None, "blue")])),
                "color": {"mode": "thresholds"}}
    if decimals is not None:
        defaults["decimals"] = decimals
    return {"type": "stat", "title": title, "description": description, "id": grid.id(),
            "datasource": PROM, "gridPos": grid.place(w, h), "targets": [q(expr, instant=True)],
            "fieldConfig": {"defaults": defaults, "overrides": []},
            "options": {"reduceOptions": {"calcs": ["lastNotNull"], "fields": "", "values": False},
                        "colorMode": "background", "graphMode": "none", "textMode": "value"}}


def breaker_timeline(grid, title, expr, w=8, h=8, description=""):
    return {"type": "state-timeline", "title": title, "description": description, "id": grid.id(),
            "datasource": PROM, "gridPos": grid.place(w, h), "targets": [q(expr, "{{name}}")],
            "fieldConfig": {"defaults": {
                "color": {"mode": "thresholds"},
                "thresholds": thresholds((None, "green"), (1, "red")),
                "mappings": [{"type": "value", "options": {
                    "0": {"text": "closed", "color": "green"},
                    "1": {"text": "open", "color": "red"}}}]}, "overrides": []},
            "options": {"showValue": "never", "mergeValues": True, "rowHeight": 0.8}}


def traces(grid, title, query, w=24, h=9, description=""):
    return {"type": "table", "title": title, "description": description, "id": grid.id(),
            "datasource": TEMPO, "gridPos": grid.place(w, h),
            "targets": [{"datasource": TEMPO, "queryType": "traceql", "query": query, "limit": 20,
                         "tableType": "traces", "refId": "A"}],
            "fieldConfig": {"defaults": {}, "overrides": []}, "options": {"showHeader": True}}


def finish(panels):
    """Gives every query a refId (A, B, ...)."""
    for panel in panels:
        for i, target in enumerate(panel.get("targets", [])):
            target.setdefault("refId", chr(ord("A") + i))
    return panels


def dashboard(uid, title, description, panels, variables=()):
    return {"uid": uid, "title": title, "description": description, "tags": ["trippulse"],
            "editable": False, "graphTooltip": 1, "refresh": "10s", "schemaVersion": 39,
            "time": {"from": "now-30m", "to": "now"}, "timezone": "browser",
            "templating": {"list": list(variables)}, "annotations": {"list": []},
            "links": [{"title": "TripPulse", "type": "dashboards", "tags": ["trippulse"], "asDropdown": False}],
            "panels": finish(panels)}


def quantile(p, metric, by="", match=""):
    group = "le" + (", " + by if by else "")
    return f'histogram_quantile({p}, sum by ({group}) (rate({metric}_bucket{{{match}}}[1m])))'


def overview():
    g = Grid()
    p = [
        stat(g, "Decision p95 (5 min)", "trippulse:decision_latency_seconds:p95_rate5m", "s",
             [(None, "green"), (1.5, "orange"), (2, "red")], decimals=2,
             description="From the disruption entering TripPulse to the saga's decision. Target: under 2 s."),
        stat(g, "Within 2 s (1 h)", "trippulse:decision_latency:good_ratio_rate1h", "percentunit",
             [(None, "red"), (0.9, "orange"), (0.95, "green")], decimals=1,
             description="Share of decisions that met the 2 s target. The SLO is 95 %."),
        stat(g, "Sagas started (5 min)", "sum(increase(trippulse_saga_started_total[5m]))", decimals=0),
        stat(g, "Rebooked (1 h)",
             'sum(increase(trippulse_rebooking_decision_latency_seconds_count{outcome="rebooked"}[1h]))'
             ' / sum(increase(trippulse_rebooking_decision_latency_seconds_count{outcome!="no_action_needed"}[1h]))',
             "percentunit", [(None, "orange"), (0.8, "green")], decimals=0,
             description="Of the bookings that needed a change, the share fixed automatically."),
        stat(g, "Messages from the LLM (1 h)",
             'sum(increase(trippulse_comms_generated_total{mode="LLM"}[1h]))'
             ' / sum(increase(trippulse_comms_generated_total[1h]))', "percentunit", decimals=0,
             description="The rest came from the template: no LLM configured, a guardrail fired, or the LLM breaker is open."),
        stat(g, "Services up", 'sum(up{job="trippulse"})', "short",
             [(None, "red"), (SERVICES, "green")], decimals=0, description=f"Out of {SERVICES}."),

        g.row("Pipeline: feed to decision to message"),
        timeseries(g, "Feed messages in", [q("sum by (source, outcome) (rate(trippulse_ingestion_events_total[1m]))",
                                             "{{source}} {{outcome}}")], "reqps",
                   description="PUBLISHED went to Kafka; DUPLICATE and IGNORED were dropped at the edge."),
        timeseries(g, "Bookings impacted, by severity", [q("sum by (band) (rate(trippulse_impact_impacts_total[1m]))",
                                                          "{{band}}")], "ops", stack=True),
        timeseries(g, "Saga outcomes", [q("sum by (outcome) (rate(trippulse_rebooking_decision_latency_seconds_count[1m]))",
                                         "{{outcome}}")], "ops", stack=True),
        timeseries(g, "Decision latency", [
            q(quantile(0.5, "trippulse_rebooking_decision_latency_seconds"), "p50"),
            q(quantile(0.95, "trippulse_rebooking_decision_latency_seconds"), "p95", exemplar=True),
            q(quantile(0.99, "trippulse_rebooking_decision_latency_seconds"), "p99")],
                   "s", w=12, line_at=2,
                   description="The red band is the 2 s target. Diamonds are exemplars: click one to open that decision's trace."),
        timeseries(g, "Share of decisions within 2 s", [
            q("trippulse:decision_latency:good_ratio_rate5m", "5 min"),
            q("trippulse:decision_latency:good_ratio_rate1h", "1 h")], "percentunit", w=6, max_value=1),
        timeseries(g, "Impact assessment latency p95", [
            q(quantile(0.95, "trippulse_impact_assessment_latency_seconds"), "alert in -> impacts out")],
                   "s", w=6, description="Inside the impact engine: alert ingested to the last impact assessed."),

        g.row("Where the time goes"),
        timeseries(g, "Saga step p95", [q(quantile(0.95, "trippulse_saga_step_seconds", "step"), "{{step}}")], "s"),
        timeseries(g, "Supplier call p95", [q(quantile(0.95, "trippulse_supplier_calls_seconds", "type"), "{{type}}")],
                   "s", description="Measured inside supplier-adapters, per supplier type."),
        breaker_timeline(g, "Supplier circuit breakers",
                         'max by (name) (resilience4j_circuitbreaker_state{state="open"})'),
        timeseries(g, "Kafka consumer lag", [q("service_topic:kafka_consumer_lag:max", "{{service}} {{topic}}")],
                   "short", description="Records waiting, worst partition per service and topic."),
        timeseries(g, "Outbox lag", [q("max by (service) (trippulse_outbox_lag_seconds)", "{{service}}")], "s",
                   description="Age of the oldest saga event not yet on Kafka."),
        timeseries(g, "Customer messages", [q("sum by (mode) (rate(trippulse_comms_generated_total[1m]))", "{{mode}}")],
                   "ops", stack=True),

        g.row("Runtime"),
        timeseries(g, "HTTP 5xx ratio", [q("service:http_server_requests:error_ratio_rate5m", "{{service}}")],
                   "percentunit"),
        timeseries(g, "Heap in use after GC", [q('max by (service) (jvm_memory_usage_after_gc{area="heap"})', "{{service}}")],
                   "percentunit", line_at=0.9, max_value=1),
        timeseries(g, "CPU", [q("max by (service) (process_cpu_usage)", "{{service}}")], "percentunit"),

        g.row("Traces"),
        traces(g, "Slowest recent traces (over 2 s)", "{ traceDuration > 2s }",
               description="Open one to follow a disruption from the feed through the saga to the customer message."),
    ]
    return dashboard("trippulse-overview", "TripPulse / Overview",
                     "The whole pipeline: is the 2 s decision target met, and if not, where the time goes.", p)


def service():
    g = Grid()
    sel = 'service="$service"'
    variable = {"name": "service", "label": "Service", "type": "query", "datasource": PROM,
                "query": {"query": "label_values(jvm_memory_used_bytes, service)", "refId": "service"},
                "definition": "label_values(jvm_memory_used_bytes, service)", "refresh": 2, "sort": 1,
                "current": {"text": "rebooking-orchestrator", "value": "rebooking-orchestrator"}}
    p = [
        g.row("HTTP"),
        timeseries(g, "Requests", [q(f'sum by (uri, status) (rate(http_server_requests_seconds_count{{{sel}, uri!~"/actuator.*"}}[1m]))',
                                     "{{status}} {{uri}}")], "reqps", w=12),
        timeseries(g, "Latency p95 by route", [q(quantile(0.95, "http_server_requests_seconds", "uri", f'{sel}, uri!~"/actuator.*"'),
                                                 "{{uri}}", exemplar=True)], "s", w=12),

        g.row("Kafka"),
        timeseries(g, "Records consumed and sent", [
            q(f"sum(rate(spring_kafka_listener_seconds_count{{{sel}}}[1m]))", "consumed"),
            q(f"sum(rate(spring_kafka_template_seconds_count{{{sel}}}[1m]))", "sent")], "ops"),
        timeseries(g, "Listener time p95", [q(quantile(0.95, "spring_kafka_listener_seconds", "", sel), "p95", exemplar=True)], "s"),
        timeseries(g, "Consumer lag", [q(f"service_topic:kafka_consumer_lag:max{{{sel}}}", "{{topic}}")], "short"),

        g.row("JVM"),
        timeseries(g, "Heap", [
            q(f'sum(jvm_memory_used_bytes{{{sel}, area="heap"}})', "used"),
            q(f'sum(jvm_memory_committed_bytes{{{sel}, area="heap"}})', "committed"),
            q(f'sum(jvm_memory_max_bytes{{{sel}, area="heap"}} > 0)', "max")], "bytes"),
        timeseries(g, "GC time", [q(f"sum by (gc) (rate(jvm_gc_pause_seconds_sum{{{sel}}}[1m]))", "{{gc}}")], "percentunit"),
        timeseries(g, "Threads and CPU", [
            q(f"jvm_threads_live_threads{{{sel}}}", "live threads")], "short"),
        timeseries(g, "Process CPU", [q(f"process_cpu_usage{{{sel}}}", "process")], "percentunit"),
        timeseries(g, "Database pool", [
            q(f"sum(hikaricp_connections_active{{{sel}}})", "active"),
            q(f"sum(hikaricp_connections_pending{{{sel}}})", "waiting")], "short",
                   description="Empty for services without a database."),
        timeseries(g, "Redis command time p95", [q(quantile(0.95, "lettuce_command_completion_seconds", "command", sel), "{{command}}")],
                   "s", description="Empty for services without Redis."),

        g.row("Traces"),
        traces(g, "Recent traces through this service", '{ resource.service.name = "$service" }'),
    ]
    return dashboard("trippulse-service", "TripPulse / Service", "One service in detail: HTTP, Kafka, JVM, pools.",
                     p, [variable])


def main():
    OUT.mkdir(exist_ok=True)
    stale = []
    for name, board in (("trippulse-overview.json", overview()), ("trippulse-service.json", service())):
        text = json.dumps(board, indent=2, sort_keys=True) + "\n"
        path = OUT / name
        if "--check" in sys.argv:
            if not path.exists() or path.read_text(encoding="utf-8") != text:
                stale.append(name)
        else:
            path.write_text(text, encoding="utf-8", newline="\n")
            print(f"wrote {path.relative_to(Path.cwd()) if path.is_relative_to(Path.cwd()) else path}")
    if stale:
        sys.exit(f"stale dashboards (run build_dashboards.py): {', '.join(stale)}")


if __name__ == "__main__":
    main()
