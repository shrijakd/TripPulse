import type { OverrideAction, SagaView, User } from './types';

/**
 * Which override buttons to offer. This only shapes the screen: the orchestrator checks the same
 * rules again with the caller's token, and its answer (403, 409) is shown if they disagree.
 */
export function isAdmin(user: User): boolean {
  return user.roles.includes('ADMIN');
}

export function availableActions(saga: SagaView, user: User): OverrideAction[] {
  if (!user.roles.includes('AGENT')) {
    return [];
  }
  if (saga.status === 'AWAITING_APPROVAL') {
    return ['approve', 'reject'];
  }
  if (saga.supersededBy) {
    return []; // already retried: act on the newer saga
  }
  if (saga.retryPolicy === 'SAFE' || (saga.retryPolicy === 'NEEDS_REVIEW' && isAdmin(user))) {
    return ['retry'];
  }
  return [];
}

/** Why there is no retry button, when there is a reason worth showing. */
export function retryHint(saga: SagaView, user: User): string | null {
  if (saga.supersededBy) {
    return 'Already retried; see the newer saga.';
  }
  if (saga.retryPolicy === 'NEEDS_REVIEW' && !isAdmin(user)) {
    return 'This saga failed mid-way; only an admin can retry it after review.';
  }
  return null;
}
