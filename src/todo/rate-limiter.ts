import type { Clock } from './clock.js';

export type RateLimitKind = 'read' | 'write';

export type RateLimitDecision =
  | { allowed: true }
  | { allowed: false; retryAfterSeconds: number };

export interface RateLimiterOptions {
  readPerMinute: number;
  writePerMinute: number;
  clock: Clock;
}

interface Bucket {
  window: number;
  read: number;
  write: number;
}

const WINDOW_MS = 60000;
const PRUNE_THRESHOLD = 1024;

function assertThreshold(value: number, name: string, max: number): void {
  if (!Number.isInteger(value) || value < 1 || value > max) {
    throw new RangeError(`${name} must be an integer between 1 and ${max}`);
  }
}

export class RateLimiter {
  private readonly buckets = new Map<string, Bucket>();
  private readonly readPerMinute: number;
  private readonly writePerMinute: number;
  private readonly clock: Clock;

  constructor(options: RateLimiterOptions) {
    assertThreshold(options.readPerMinute, 'readPerMinute', 100000);
    assertThreshold(options.writePerMinute, 'writePerMinute', 10000);
    this.readPerMinute = options.readPerMinute;
    this.writePerMinute = options.writePerMinute;
    this.clock = options.clock;
  }

  check(ownerId: string, kind: RateLimitKind): RateLimitDecision {
    const now = this.clock.now();
    const window = Math.floor(now / WINDOW_MS);
    let bucket = this.buckets.get(ownerId);
    if (bucket === undefined || bucket.window !== window) {
      bucket = { window, read: 0, write: 0 };
      this.buckets.set(ownerId, bucket);
    }
    const limit = kind === 'read' ? this.readPerMinute : this.writePerMinute;
    const current = kind === 'read' ? bucket.read : bucket.write;
    if (current >= limit) {
      const remainingMs = WINDOW_MS - (now % WINDOW_MS);
      const retryAfterSeconds = Math.min(60, Math.max(1, Math.ceil(remainingMs / 1000)));
      return { allowed: false, retryAfterSeconds };
    }
    if (kind === 'read') {
      bucket.read += 1;
    } else {
      bucket.write += 1;
    }
    if (this.buckets.size > PRUNE_THRESHOLD) {
      for (const [key, entry] of this.buckets) {
        if (entry.window !== window) {
          this.buckets.delete(key);
        }
      }
    }
    return { allowed: true };
  }
}
