import { SessionResponse } from '../services/auth';

/** Shared test data for unit tests. */
export const SESSION: SessionResponse = {
  accessToken: 'access-1',
  tokenType: 'Bearer',
  expiresIn: 900,
  user: {
    id: '7f1c0d1e-0000-4000-8000-000000000001',
    username: 'alice',
    email: 'alice@example.com',
    role: 'CUSTOMER',
    twoFactorEnabled: true,
    avatarUrl: null,
    createdAt: '2026-12-01T10:00:00Z',
  },
};

