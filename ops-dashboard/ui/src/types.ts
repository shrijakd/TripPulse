// Mirrors the dashboard's JSON (com.trippulse.dashboard.domain.Views and LiveUpdates).

export interface Place {
  code: string;
  name: string;
  lat: number;
  lon: number;
}

export interface DisruptionView {
  key: string;
  scopeType: string;
  type: string;
  alertLevel: string;
  windowStart: string | null;
  windowEnd: string | null;
  description: string | null;
  places: Place[];
  source: string | null;
  alertCount: number;
  firstAlertAt: string | null;
  lastAlertAt: string | null;
  affectedBookings: number;
}

export interface MessageView {
  messageId: string;
  sagaId: string;
  outcomeStatus: string;
  mode: string;
  fallbackReason: string | null;
  language: string;
  subject: string;
  headline: string;
  riskFlags: string[];
  generatedAt: string;
}

export interface BookingView {
  bookingId: string;
  customer: string | null;
  language: string | null;
  impactKey: string | null;
  disruptionType: string | null;
  severityBand: string | null;
  severityScore: number;
  affectedItems: number;
  impactedAt: string | null;
  latestSagaId: string | null;
  sagaStatus: string | null;
  step: string | null;
  outcome: string | null;
  sagaCount: number;
  latestMessage: MessageView | null;
  updatedAt: string | null;
}

export interface ProgressEntry {
  sequence: number;
  step: string;
  stepStatus: string;
  attempt: number;
  detail: string | null;
  at: string;
}

export type RetryPolicy = 'SAFE' | 'NEEDS_REVIEW' | 'NOT_RETRYABLE';

export interface SagaView {
  sagaId: string;
  bookingId: string;
  impactId: string;
  status: string | null;
  step: string | null;
  stepStatus: string | null;
  attempt: number;
  detail: string | null;
  sequence: number;
  startedAt: string | null;
  updatedAt: string | null;
  outcome: string | null;
  failedStep: string | null;
  failureReason: string | null;
  retryPolicy: RetryPolicy;
  supersededBy: string | null;
  timeline: ProgressEntry[];
  messageId: string | null;
}

export interface OpsSnapshot {
  version: number;
  at: string;
  disruptions: DisruptionView[];
  bookings: BookingView[];
  sagas: SagaView[];
}

export interface OpsDelta {
  fromVersion: number;
  toVersion: number;
  at: string;
  disruptions: DisruptionView[];
  bookings: BookingView[];
  sagas: SagaView[];
  removed: { disruptions: string[]; bookings: string[]; sagas: string[] };
}

export interface User {
  username: string;
  name: string;
  roles: string[];
}

export interface Session {
  token: string;
  expiresAt: string;
  user: User;
}

export type OverrideAction = 'approve' | 'reject' | 'retry';
