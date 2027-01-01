import { describe, expect, it } from 'vitest';
import { identityFieldOf } from './identity-field';

describe('identityFieldOf', () => {
  it('knows a renamed field by its key', () => {
    expect(identityFieldOf('Phone Number', 'phone_number')).toBe('phone');
    expect(identityFieldOf('Work email', 'email_inst_123')).toBe('email');
    expect(identityFieldOf('Name of staff member', 'full_name_inst_123')).toBe('fullName');
  });

  it('lets the label decide first, so split names stay split', () => {
    expect(identityFieldOf('First Name', 'full_name')).toBe('firstName');
    expect(identityFieldOf('Last Name', 'last_name_inst_123')).toBe('lastName');
    expect(identityFieldOf('Mobile', undefined)).toBe('phone');
  });

  it('leaves other fields alone', () => {
    expect(identityFieldOf('Phone type', 'phone_type_inst_123')).toBeNull();
    expect(identityFieldOf('Emergency email', 'emergency_email')).toBeNull();
  });
});
