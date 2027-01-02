import { UsernameStrategy, PasswordStrategy } from "@/config/signup/defaultSignupSettings";

/**
 * Generates a username based on the specified strategy
 */
export function generateUsername(strategy: UsernameStrategy, email: string, existingUsername?: string): string {
  switch (strategy) {
    case 'email':
      // Use email as username
      const username = email.split('@')[0];
      return username;
      
    case 'random':
      // Generate random username in format user_xxxxxx
      const randomSuffix = Math.random().toString(36).substring(2, 8);
      const randomUsername = `user_${randomSuffix}`;
      return randomUsername;
      
    case 'manual':
      // Return existing username if provided, otherwise empty string
      if (existingUsername) {
        return existingUsername;
      }
      return '';
      
    case 'both':
      // Try email first, fallback to random if email is too long
      const emailUsername = email.split('@')[0];
      if (emailUsername.length <= 20) {
        return emailUsername;
      } else {
        const fallbackUsername = `user_${Math.random().toString(36).substring(2, 8)}`;
        return fallbackUsername;
      }
      
    case ' ':
    default:
      // Empty or invalid strategy - return empty string
      return '';
  }
}

/** A whole number from 0 up to (not including) `max`, from the browser's secure generator. */
function randomBelow(max: number): number {
  const limit = Math.floor(0x100000000 / max) * max;
  const box = new Uint32Array(1);
  let value: number;
  do {
    crypto.getRandomValues(box);
    value = box[0] ?? 0;
  } while (value >= limit);
  return value % max;
}

/**
 * Generates a password based on the specified strategy
 */
export function generatePassword(strategy: PasswordStrategy, existingPassword?: string): string {
  switch (strategy) {
    case 'autoRandom':
      // Generate secure 12-character password
      const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!@#$%^&*';
      const picked = [
        chars.charAt(randomBelow(26)), // Uppercase
        chars.charAt(26 + randomBelow(26)), // Lowercase
        chars.charAt(52 + randomBelow(10)), // Number
        chars.charAt(62 + randomBelow(8)), // Special char
      ];
      
      // Fill remaining characters randomly
      while (picked.length < 12) {
        picked.push(chars.charAt(randomBelow(chars.length)));
      }
      
      // Shuffle, so the four required characters are not always first
      for (let i = picked.length - 1; i > 0; i--) {
        const j = randomBelow(i + 1);
        [picked[i], picked[j]] = [picked[j] as string, picked[i] as string];
      }
      
      return picked.join('');
      
    case 'manual':
      // Return existing password if provided, otherwise empty string
      if (existingPassword) {
        return existingPassword;
      }
      return '';
      
    case ' ':
    default:
      // Empty or invalid strategy - return empty string
      return '';
  }
}

/**
 * Determines if credentials are required based on strategies
 */
export function areCredentialsRequired(usernameStrategy: UsernameStrategy, passwordStrategy: PasswordStrategy): {
  needsUsername: boolean;
  needsPassword: boolean;
} {
  const needsUsername = usernameStrategy === 'manual' || usernameStrategy === ' ';
  const needsPassword = passwordStrategy === 'manual' || passwordStrategy === ' ';
  
  return { needsUsername, needsPassword };
}

/**
 * Generates both username and password based on strategies
 */
export function generateCredentials(
  usernameStrategy: UsernameStrategy,
  passwordStrategy: PasswordStrategy,
  email: string,
  existingUsername?: string,
  existingPassword?: string
): {
  username: string;
  password: string;
  needsManualInput: boolean;
} {
  const username = generateUsername(usernameStrategy, email, existingUsername);
  const password = generatePassword(passwordStrategy, existingPassword);
  
  const needsManualInput = (usernameStrategy === 'manual' && !username) || 
                           (passwordStrategy === 'manual' && !password);
  
  return {
    username,
    password,
    needsManualInput
  };
}
