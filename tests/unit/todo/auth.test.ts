import { describe, expect, it } from 'vitest';
import type { IncomingMessage } from 'node:http';
import {
  createLocalLoopbackOwnerResolver,
  type OwnerResolver,
} from '../../../src/todo/auth.js';

function fakeRequest(remoteAddress: string | undefined): IncomingMessage {
  return { socket: { remoteAddress } } as unknown as IncomingMessage;
}

describe('todo auth: local loopback resolver', () => {
  it('accepts loopback source addresses and returns the local owner context', () => {
    const resolver = createLocalLoopbackOwnerResolver('local-owner');
    for (const address of ['127.0.0.1', '::1', '::ffff:127.0.0.1']) {
      expect(resolver(fakeRequest(address))).toEqual({ ownerId: 'local-owner' });
    }
  });

  it('returns null for non-loopback or missing source addresses', () => {
    const resolver = createLocalLoopbackOwnerResolver('local-owner');
    for (const address of ['192.168.1.10', '10.0.0.1', '::ffff:192.168.1.10', '2001:db8::1', '', undefined]) {
      expect(resolver(fakeRequest(address))).toBeNull();
    }
  });

  it('supports injecting a custom host resolver with multiple owners or missing identity', () => {
    const resolver: OwnerResolver = (req) => {
      const owner = req.headers['x-test-owner'];
      if (owner === 'ownerA' || owner === 'ownerB') return { ownerId: owner };
      return null;
    };
    const reqA = { headers: { 'x-test-owner': 'ownerA' } } as unknown as IncomingMessage;
    const reqB = { headers: { 'x-test-owner': 'ownerB' } } as unknown as IncomingMessage;
    const reqNone = { headers: {} } as unknown as IncomingMessage;
    expect(resolver(reqA)).toEqual({ ownerId: 'ownerA' });
    expect(resolver(reqB)).toEqual({ ownerId: 'ownerB' });
    expect(resolver(reqNone)).toBeNull();
  });
});
