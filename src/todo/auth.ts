import type { IncomingMessage } from 'node:http';
import type { OwnerContext } from './types.js';

export type OwnerResolver = (req: IncomingMessage) => OwnerContext | null;

const LOOPBACK_ADDRESSES = new Set(['127.0.0.1', '::1', '::ffff:127.0.0.1']);

export function createLocalLoopbackOwnerResolver(localOwnerId: string): OwnerResolver {
  return (req) => {
    const address = req.socket?.remoteAddress;
    if (typeof address === 'string' && LOOPBACK_ADDRESSES.has(address)) {
      return { ownerId: localOwnerId };
    }
    return null;
  };
}
