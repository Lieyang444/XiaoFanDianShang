import { describe, expect, it } from 'vitest';
import { systemClock } from '../../../src/todo/clock.js';
import type { Clock } from '../../../src/todo/clock.js';

describe('todo clock', () => {
  it('systemClock returns current UTC epoch milliseconds', () => {
    const before = Date.now();
    const now = systemClock.now();
    const after = Date.now();
    expect(Number.isInteger(now)).toBe(true);
    expect(now).toBeGreaterThanOrEqual(before);
    expect(now).toBeLessThanOrEqual(after);
  });

  it('supports injectable clock implementations', () => {
    let current = 1700000000000;
    const clock: Clock = { now: () => current };
    expect(clock.now()).toBe(1700000000000);
    current += 5;
    expect(clock.now()).toBe(1700000000005);
  });
});
