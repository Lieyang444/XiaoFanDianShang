import { describe, expect, it } from 'vitest';
import type { Clock } from '../../../src/todo/clock.js';
import { RateLimiter } from '../../../src/todo/rate-limiter.js';

function makeClock(start = 60000): Clock & { set(ms: number): void; advance(ms: number): void } {
  let current = start;
  return {
    now: () => current,
    set(ms: number) {
      current = ms;
    },
    advance(ms: number) {
      current += ms;
    },
  };
}

describe('todo rate limiter', () => {
  it('enforces write limit N allowed and N+1 rejected', () => {
    const clock = makeClock();
    const limiter = new RateLimiter({ readPerMinute: 5, writePerMinute: 2, clock });
    expect(limiter.check('ownerA', 'write').allowed).toBe(true);
    expect(limiter.check('ownerA', 'write').allowed).toBe(true);
    const third = limiter.check('ownerA', 'write');
    expect(third.allowed).toBe(false);
    if (!third.allowed) {
      expect(third.retryAfterSeconds).toBe(60);
    }
  });

  it('enforces read limit independently from write bucket', () => {
    const clock = makeClock(60000 + 30000);
    const limiter = new RateLimiter({ readPerMinute: 2, writePerMinute: 1, clock });
    expect(limiter.check('ownerA', 'read').allowed).toBe(true);
    expect(limiter.check('ownerA', 'read').allowed).toBe(true);
    const denied = limiter.check('ownerA', 'read');
    expect(denied.allowed).toBe(false);
    if (!denied.allowed) {
      expect(denied.retryAfterSeconds).toBe(30);
    }
    expect(limiter.check('ownerA', 'write').allowed).toBe(true);
  });

  it('isolates owners', () => {
    const clock = makeClock(60000);
    const limiter = new RateLimiter({ readPerMinute: 1, writePerMinute: 1, clock });
    expect(limiter.check('ownerA', 'write').allowed).toBe(true);
    expect(limiter.check('ownerA', 'write').allowed).toBe(false);
    expect(limiter.check('ownerB', 'write').allowed).toBe(true);
    expect(limiter.check('ownerB', 'read').allowed).toBe(true);
    expect(limiter.check('ownerB', 'read').allowed).toBe(false);
  });

  it('resets on the next UTC minute boundary', () => {
    const clock = makeClock(60000 * 10 + 59999);
    const limiter = new RateLimiter({ readPerMinute: 1, writePerMinute: 1, clock });
    expect(limiter.check('ownerA', 'read').allowed).toBe(true);
    const denied = limiter.check('ownerA', 'read');
    expect(denied.allowed).toBe(false);
    if (!denied.allowed) expect(denied.retryAfterSeconds).toBe(1);
    clock.set(60000 * 11);
    expect(limiter.check('ownerA', 'read').allowed).toBe(true);
  });

  it('computes Retry-After between 1 and 60 integer seconds', () => {
    const clock = makeClock(60000 * 3 + 0.4);
    const limiter = new RateLimiter({ readPerMinute: 1, writePerMinute: 1, clock });
    expect(limiter.check('ownerA', 'read').allowed).toBe(true);
    const denied = limiter.check('ownerA', 'read');
    expect(denied.allowed).toBe(false);
    if (!denied.allowed) {
      expect(Number.isInteger(denied.retryAfterSeconds)).toBe(true);
      expect(denied.retryAfterSeconds).toBeGreaterThanOrEqual(1);
      expect(denied.retryAfterSeconds).toBeLessThanOrEqual(60);
      expect(denied.retryAfterSeconds).toBe(60);
    }
  });

  it('does not count rejected requests against the bucket', () => {
    const clock = makeClock(60000 + 1000);
    const limiter = new RateLimiter({ readPerMinute: 1, writePerMinute: 1, clock });
    expect(limiter.check('ownerA', 'write').allowed).toBe(true);
    const first = limiter.check('ownerA', 'write');
    const second = limiter.check('ownerA', 'write');
    expect(first).toEqual(second);
  });

  it('rejects invalid thresholds', () => {
    const clock = makeClock();
    expect(() => new RateLimiter({ readPerMinute: 0, writePerMinute: 1, clock })).toThrow();
    expect(() => new RateLimiter({ readPerMinute: 1, writePerMinute: 0, clock })).toThrow();
    expect(() => new RateLimiter({ readPerMinute: 1.5, writePerMinute: 1, clock })).toThrow();
    expect(() => new RateLimiter({ readPerMinute: 100001, writePerMinute: 1, clock })).toThrow();
    expect(() => new RateLimiter({ readPerMinute: 1, writePerMinute: 10001, clock })).toThrow();
  });

  it('continues to work across many owners and windows', () => {
    const clock = makeClock(60000);
    const limiter = new RateLimiter({ readPerMinute: 1, writePerMinute: 1, clock });
    for (let i = 0; i < 1200; i += 1) {
      const decision = limiter.check(`owner-${i}`, 'read');
      expect(decision.allowed).toBe(true);
    }
    clock.advance(60000);
    expect(limiter.check('owner-0', 'read').allowed).toBe(true);
  });
});
