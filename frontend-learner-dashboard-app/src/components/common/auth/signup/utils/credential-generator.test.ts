import { describe, expect, it, vi } from 'vitest';
import { generatePassword } from './credential-generator';

describe('generatePassword', () => {
  it('makes 12 characters with an upper-case and a lower-case letter, a number and a symbol', () => {
    for (let i = 0; i < 300; i++) {
      const password = generatePassword('autoRandom');
      expect(password).toHaveLength(12);
      expect(password).toMatch(/[A-Z]/);
      expect(password).toMatch(/[a-z]/);
      expect(password).toMatch(/[0-9]/);
      expect(password).toMatch(/[!@#$%^&*]/);
      expect(password).toMatch(/^[A-Za-z0-9!@#$%^&*]+$/);
    }
  });

  it('uses the secure generator only', () => {
    const plain = vi.spyOn(Math, 'random');
    const passwords = new Set(Array.from({ length: 200 }, () => generatePassword('autoRandom')));
    expect(passwords.size).toBe(200);
    expect(plain).not.toHaveBeenCalled();
    plain.mockRestore();
  });

  it('keeps a password the person typed', () => {
    expect(generatePassword('manual', 'typed-by-hand')).toBe('typed-by-hand');
  });
});
