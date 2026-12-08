import { describe, expect, it } from 'vitest';
import { AIRPORTS, project, radiusFor, VIEW } from './geo';
import { ago, label } from './format';

describe('map projection', () => {
  it('keeps every demo airport inside the map', () => {
    for (const airport of AIRPORTS) {
      const p = project(airport);
      expect(p.x).toBeGreaterThanOrEqual(0);
      expect(p.x).toBeLessThanOrEqual(VIEW.width);
      expect(p.y).toBeGreaterThanOrEqual(0);
      expect(p.y).toBeLessThanOrEqual(VIEW.height);
    }
  });

  it('puts north up and east right', () => {
    const london = project({ lat: 51.47, lon: -0.45 });
    const rome = project({ lat: 41.8, lon: 12.24 });
    expect(rome.x).toBeGreaterThan(london.x);
    expect(rome.y).toBeGreaterThan(london.y);
  });

  it('grows markers gently and caps them', () => {
    expect(radiusFor(0)).toBe(7);
    expect(radiusFor(100)).toBeGreaterThan(radiusFor(10));
    expect(radiusFor(1_000_000)).toBe(26);
  });
});

describe('formatting', () => {
  it('says how long ago', () => {
    const now = new Date('2026-12-07T10:00:00Z');
    expect(ago('2026-12-07T09:59:58Z', now)).toBe('just now');
    expect(ago('2026-12-07T09:59:30Z', now)).toBe('30s ago');
    expect(ago('2026-12-07T09:30:00Z', now)).toBe('30m ago');
    expect(ago(null, now)).toBe('');
  });

  it('turns constants into words', () => {
    expect(label('AWAITING_APPROVAL')).toBe('Awaiting approval');
    expect(label(null)).toBe('');
  });
});
