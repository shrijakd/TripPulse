import { describe, expect, it } from 'vitest';
import { availableActions, retryHint } from './permissions';
import type { SagaView, User } from './types';

const agent: User = { username: 'agent', name: 'Agent', roles: ['AGENT'] };
const admin: User = { username: 'admin', name: 'Admin', roles: ['ADMIN', 'AGENT'] };

function saga(patch: Partial<SagaView>): SagaView {
  return {
    sagaId: 's1', bookingId: 'B1', impactId: 'i1', status: 'RUNNING', step: null, stepStatus: null, attempt: 1,
    detail: null, sequence: 1, startedAt: null, updatedAt: null, outcome: null, failedStep: null, failureReason: null,
    retryPolicy: 'NOT_RETRYABLE', supersededBy: null, timeline: [], messageId: null, ...patch,
  };
}

describe('override buttons', () => {
  it('offers approve and reject while a saga waits for approval', () => {
    expect(availableActions(saga({ status: 'AWAITING_APPROVAL' }), agent)).toEqual(['approve', 'reject']);
  });

  it('lets an agent retry a saga that was cleanly undone', () => {
    expect(availableActions(saga({ status: 'COMPENSATED', retryPolicy: 'SAFE' }), agent)).toEqual(['retry']);
    expect(availableActions(saga({ status: 'REJECTED', retryPolicy: 'SAFE' }), agent)).toEqual(['retry']);
  });

  it('keeps the retry of a failed saga for admins and says why', () => {
    const failed = saga({ status: 'FAILED', retryPolicy: 'NEEDS_REVIEW' });
    expect(availableActions(failed, agent)).toEqual([]);
    expect(retryHint(failed, agent)).toMatch(/admin/);
    expect(availableActions(failed, admin)).toEqual(['retry']);
    expect(retryHint(failed, admin)).toBeNull();
  });

  it('offers nothing on a running, completed or already retried saga, or without a role', () => {
    expect(availableActions(saga({ status: 'RUNNING' }), admin)).toEqual([]);
    expect(availableActions(saga({ status: 'COMPLETED' }), admin)).toEqual([]);
    const retried = saga({ status: 'COMPENSATED', retryPolicy: 'SAFE', supersededBy: 's2' });
    expect(availableActions(retried, admin)).toEqual([]);
    expect(retryHint(retried, admin)).toMatch(/newer saga/);
    expect(availableActions(saga({ status: 'AWAITING_APPROVAL' }), { ...agent, roles: [] })).toEqual([]);
  });
});
