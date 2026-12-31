import { describe, expect, it } from 'vitest';
import { defaultIdGenerator } from '../../../src/todo/id-generator.js';

describe('todo id generator', () => {
  it('generates 22-character URL-safe ids matching the id pattern', () => {
    for (let i = 0; i < 50; i += 1) {
      const id = defaultIdGenerator.next();
      expect(id).toMatch(/^[A-Za-z0-9_-]{22,64}$/);
      expect(id).toHaveLength(22);
    }
  });

  it('generates unique random ids', () => {
    const ids = new Set<string>();
    for (let i = 0; i < 200; i += 1) {
      ids.add(defaultIdGenerator.next());
    }
    expect(ids.size).toBe(200);
  });
});
