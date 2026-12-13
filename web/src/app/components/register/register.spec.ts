import { PASSWORD_POLICY } from './register';

describe('PASSWORD_POLICY', () => {
  it('matches the server rule', () => {
    expect(PASSWORD_POLICY.test('Str0ng!Passw0rd')).toBe(true);
    expect(PASSWORD_POLICY.test('Str0ng Passw0rd')).toBe(true); // a space counts as a symbol, like on the server
    expect(PASSWORD_POLICY.test('Sh0rt!')).toBe(false);
    expect(PASSWORD_POLICY.test('n0symbolsHere1')).toBe(false);
    expect(PASSWORD_POLICY.test('NO-LOWERCASE-1')).toBe(false);
    expect(PASSWORD_POLICY.test('A1!' + 'a'.repeat(70))).toBe(false); // over bcrypt's 72-byte limit
  });
});
