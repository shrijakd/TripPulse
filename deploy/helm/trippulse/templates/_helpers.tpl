{{/* Release-scoped names: <release>-<service>, cut to the 63 characters Kubernetes allows. */}}
{{- define "trippulse.fullname" -}}
{{- if contains .Chart.Name .Release.Name -}}
{{- .Release.Name | trunc 63 | trimSuffix "-" -}}
{{- else -}}
{{- printf "%s-%s" .Release.Name .Chart.Name | trunc 63 | trimSuffix "-" -}}
{{- end -}}
{{- end -}}

{{- define "trippulse.serviceName" -}}
{{- printf "%s-%s" (include "trippulse.fullname" .root) .name | trunc 63 | trimSuffix "-" -}}
{{- end -}}

{{/* Labels on every object, minus app.kubernetes.io/instance (which the two below add once). */}}
{{- define "trippulse.chartLabels" -}}
helm.sh/chart: {{ printf "%s-%s" .Chart.Name .Chart.Version | replace "+" "_" }}
app.kubernetes.io/part-of: trippulse
app.kubernetes.io/version: {{ .Chart.AppVersion | quote }}
app.kubernetes.io/managed-by: {{ .Release.Service }}
{{- end -}}

{{/* Labels for release-wide objects (service account, rules, dashboards). */}}
{{- define "trippulse.labels" -}}
{{ include "trippulse.chartLabels" . }}
app.kubernetes.io/instance: {{ .Release.Name }}
{{- end -}}

{{/* Selector labels: stable for the life of a release (selectors are immutable). */}}
{{- define "trippulse.selectorLabels" -}}
app.kubernetes.io/name: {{ .name }}
app.kubernetes.io/instance: {{ .root.Release.Name }}
{{- end -}}

{{- define "trippulse.serviceLabels" -}}
{{ include "trippulse.chartLabels" .root }}
{{ include "trippulse.selectorLabels" . }}
app.kubernetes.io/component: {{ .name }}
{{- end -}}

{{- define "trippulse.serviceAccountName" -}}
{{- if .Values.serviceAccount.create -}}
{{- default (include "trippulse.fullname" .) .Values.serviceAccount.name -}}
{{- else -}}
{{- default "default" .Values.serviceAccount.name -}}
{{- end -}}
{{- end -}}

{{- define "trippulse.image" -}}
{{- $v := .root.Values.image -}}
{{- $tag := default .root.Chart.AppVersion $v.tag -}}
{{- if $v.registry -}}
{{- printf "%s/%s/%s:%s" $v.registry $v.repository .name $tag -}}
{{- else -}}
{{- printf "%s/%s:%s" $v.repository .name $tag -}}
{{- end -}}
{{- end -}}

{{/* In-cluster URL of a TripPulse service. */}}
{{- define "trippulse.url" -}}
{{- printf "http://%s:8080" (include "trippulse.serviceName" .) -}}
{{- end -}}

{{/* Fails the render when the dashboard would run several replicas without a shared signing key. */}}
{{- define "trippulse.validate" -}}
{{- $dash := index .Values.services "ops-dashboard" -}}
{{- if and $dash.enabled (not .Values.auth.signingKeySecret) -}}
{{- if or (gt (int $dash.replicas) 1) (and $dash.autoscaling $dash.autoscaling.enabled) -}}
{{- fail "auth.signingKeySecret is required when ops-dashboard runs more than one replica: every replica must sign tokens with the same key" -}}
{{- end -}}
{{- end -}}
{{- end -}}

{{/* Settings every service shares. */}}
{{- define "trippulse.commonEnv" -}}
{{- $v := .root.Values -}}
- name: TRIPPULSE_JWT_JWK_SET_URI
  value: {{ printf "%s/.well-known/jwks.json" (include "trippulse.url" (dict "root" .root "name" "ops-dashboard")) | quote }}
- name: KAFKA_BOOTSTRAP_SERVERS
  value: {{ $v.kafka.bootstrapServers | quote }}
- name: SCHEMA_REGISTRY_URL
  value: {{ $v.schemaRegistry.url | quote }}
- name: AUTO_REGISTER_SCHEMAS
  value: {{ $v.schemaRegistry.autoRegisterSchemas | quote }}
- name: MANAGEMENT_TRACING_SAMPLING_PROBABILITY
  value: {{ $v.tracing.samplingProbability | quote }}
{{- with $v.tracing.otlpEndpoint }}
- name: MANAGEMENT_OTLP_TRACING_ENDPOINT
  value: {{ . | quote }}
{{- end }}
{{- with $v.logging.structuredFormat }}
- name: LOGGING_STRUCTURED_FORMAT_CONSOLE
  value: {{ . | quote }}
{{- end }}
{{- end -}}

{{- define "trippulse.postgresEnv" -}}
- name: POSTGRES_HOST
  value: {{ .root.Values.postgres.host | quote }}
- name: POSTGRES_PORT
  value: {{ .root.Values.postgres.port | quote }}
- name: POSTGRES_PASSWORD
  valueFrom:
    secretKeyRef:
      name: {{ required "postgres.passwordsSecret is required" .root.Values.postgres.passwordsSecret }}
      key: {{ .name }}
{{- end -}}

{{- define "trippulse.redisEnv" -}}
- name: REDIS_HOST
  value: {{ .root.Values.redis.host | quote }}
- name: REDIS_PORT
  value: {{ .root.Values.redis.port | quote }}
{{- end -}}

{{/* What each service needs on top of the common settings. */}}
{{- define "trippulse.serviceEnv" -}}
{{- $v := .root.Values -}}
{{- if eq .name "ingestion-service" }}
{{ include "trippulse.redisEnv" . }}
{{- else if eq .name "impact-engine" }}
- name: STREAMS_STATE_DIR
  value: /var/lib/trippulse/streams
- name: KAFKA_REPLICATION_FACTOR
  value: {{ $v.kafka.replicationFactor | quote }}
{{- else if eq .name "rebooking-orchestrator" }}
{{ include "trippulse.postgresEnv" . }}
{{ include "trippulse.redisEnv" . }}
- name: SUPPLIER_ADAPTERS_URL
  value: {{ include "trippulse.url" (dict "root" .root "name" "supplier-adapters") | quote }}
{{- else if eq .name "ai-communication-service" }}
{{ include "trippulse.postgresEnv" . }}
- name: TRIPPULSE_LLM_PROVIDER
  value: {{ $v.llm.provider | quote }}
- name: ANTHROPIC_MODEL
  value: {{ $v.llm.anthropicModel | quote }}
{{- if $v.llm.apiKeySecret }}
- name: ANTHROPIC_API_KEY
  valueFrom:
    secretKeyRef: { name: {{ $v.llm.apiKeySecret | quote }}, key: anthropic-api-key, optional: true }
- name: OPENAI_API_KEY
  valueFrom:
    secretKeyRef: { name: {{ $v.llm.apiKeySecret | quote }}, key: openai-api-key, optional: true }
{{- else if ne $v.llm.provider "none" }}
{{- fail (printf "llm.apiKeySecret is required with llm.provider=%s" $v.llm.provider) }}
{{- end }}
{{- else if eq .name "ops-dashboard" }}
- name: TRIPPULSE_ORCHESTRATOR_URL
  value: {{ include "trippulse.url" (dict "root" .root "name" "rebooking-orchestrator") | quote }}
- name: TRIPPULSE_COMMS_URL
  value: {{ include "trippulse.url" (dict "root" .root "name" "ai-communication-service") | quote }}
- name: DASHBOARD_TOKEN_TTL
  value: {{ $v.auth.tokenTtl | quote }}
- name: DASHBOARD_AGENT_PASSWORD
  valueFrom:
    secretKeyRef: { name: {{ required "auth.usersSecret is required" $v.auth.usersSecret | quote }}, key: agent-password }
- name: DASHBOARD_ADMIN_PASSWORD
  valueFrom:
    secretKeyRef: { name: {{ $v.auth.usersSecret | quote }}, key: admin-password }
{{- if $v.auth.signingKeySecret }}
- name: DASHBOARD_SIGNING_KEY_LOCATION
  value: file:/etc/trippulse/signing-key/signing-key.pem
{{- end }}
{{- if $v.ingress.enabled }}
- name: DASHBOARD_ALLOWED_ORIGINS
  value: {{ printf "https://%s" $v.ingress.host | quote }}
{{- end }}
{{- end }}
{{- range $key, $value := .service.env }}
- name: {{ $key }}
  value: {{ $value | quote }}
{{- end }}
{{- end -}}

{{/* The pod template shared by the Deployments and the impact engine's StatefulSet. */}}
{{- define "trippulse.podTemplate" -}}
{{- $v := .root.Values -}}
metadata:
  labels:
    {{- include "trippulse.serviceLabels" . | nindent 4 }}
  annotations:
    prometheus.io/scrape: "true"
    prometheus.io/port: "8080"
    prometheus.io/path: /actuator/prometheus
    {{- with $v.defaults.podAnnotations }}
    {{- toYaml . | nindent 4 }}
    {{- end }}
spec:
  serviceAccountName: {{ include "trippulse.serviceAccountName" .root }}
  automountServiceAccountToken: false       # no service calls the Kubernetes API
  {{- with $v.imagePullSecrets }}
  imagePullSecrets:
    {{- toYaml . | nindent 4 }}
  {{- end }}
  securityContext:
    {{- toYaml $v.podSecurityContext | nindent 4 }}
  terminationGracePeriodSeconds: {{ $v.defaults.terminationGracePeriodSeconds }}
  topologySpreadConstraints:
    - maxSkew: 1
      topologyKey: kubernetes.io/hostname
      whenUnsatisfiable: ScheduleAnyway
      labelSelector:
        matchLabels:
          {{- include "trippulse.selectorLabels" . | nindent 10 }}
  {{- with (default $v.defaults.nodeSelector .service.nodeSelector) }}
  nodeSelector:
    {{- toYaml . | nindent 4 }}
  {{- end }}
  {{- with (default $v.defaults.tolerations .service.tolerations) }}
  tolerations:
    {{- toYaml . | nindent 4 }}
  {{- end }}
  containers:
    - name: {{ .name }}
      image: {{ include "trippulse.image" . | quote }}
      imagePullPolicy: {{ $v.image.pullPolicy }}
      ports:
        - name: http
          containerPort: 8080
      env:
        {{- include "trippulse.commonEnv" . | nindent 8 }}
        {{- include "trippulse.serviceEnv" . | trim | nindent 8 }}
      resources:
        {{- toYaml .service.resources | nindent 8 }}
      securityContext:
        {{- toYaml $v.securityContext | nindent 8 }}
      # Spring Boot's probe groups: liveness = the JVM is not stuck; readiness = it can take work
      # (Kafka, database, Redis reachable). The startup probe gives a cold JVM time to start.
      startupProbe:
        httpGet: { path: /actuator/health/liveness, port: http }
        periodSeconds: 5
        failureThreshold: 36
      livenessProbe:
        httpGet: { path: /actuator/health/liveness, port: http }
        periodSeconds: 10
        failureThreshold: 3
      readinessProbe:
        httpGet: { path: /actuator/health/readiness, port: http }
        periodSeconds: 5
        failureThreshold: 3
      lifecycle:
        # Let the endpoints controller take the pod out of rotation before Spring starts its
        # graceful shutdown.
        preStop:
          exec:
            command: ["sh", "-c", "sleep 5"]
      volumeMounts:
        - name: tmp
          mountPath: /tmp
        {{- if eq .name "impact-engine" }}
        - name: streams-state
          mountPath: /var/lib/trippulse/streams
        {{- end }}
        {{- if and (eq .name "ops-dashboard") $v.auth.signingKeySecret }}
        - name: signing-key
          mountPath: /etc/trippulse/signing-key
          readOnly: true
        {{- end }}
  volumes:
    - name: tmp
      emptyDir:
        sizeLimit: 256Mi
    {{- if and (eq .name "ops-dashboard") $v.auth.signingKeySecret }}
    - name: signing-key
      secret:
        secretName: {{ $v.auth.signingKeySecret }}
        defaultMode: 0440           # group-readable: fsGroup makes the app user the group
        items:
          - key: signing-key.pem
            path: signing-key.pem
    {{- end }}
{{- end -}}
