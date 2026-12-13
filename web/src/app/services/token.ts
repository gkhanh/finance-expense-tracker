import { Injectable } from '@angular/core';

/**
 * Holds the access token in memory only.
 *
 * Not in localStorage or sessionStorage: any script running on the page (an XSS bug, a
 * compromised dependency) can read those. A page reload loses the token, which is fine: the
 * app gets a new one from /api/auth/refresh using the HttpOnly refresh cookie.
 */
@Injectable({ providedIn: 'root' })
export class TokenService {
  private accessToken: string | null = null;

  getToken(): string | null {
    return this.accessToken;
  }

  saveToken(token: string): void {
    this.accessToken = token;
  }

  clearToken(): void {
    this.accessToken = null;
  }
}
