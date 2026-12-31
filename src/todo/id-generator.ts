import { randomBytes } from 'node:crypto';

export interface IdGenerator {
  next(): string;
}

export const defaultIdGenerator: IdGenerator = {
  next: () => randomBytes(16).toString('base64url'),
};
