import { HttpClient } from '@angular/common/http';
import { Injectable, signal } from '@angular/core';
import { Observable, catchError, finalize, firstValueFrom, map, of, shareReplay, tap, throwError } from 'rxjs';
import { API_CONFIG } from '../config';
import { TokenService } from './token';

export type ChallengeStatus = 'MFA_REQUIRED' | 'MFA_SETUP_REQUIRED';
export type MfaMethod = 'TOTP' | 'EMAIL';

/** Result of the first login step: the second factor is still missing. */
export interface ChallengeResponse {
  status: ChallengeStatus;
  challengeId: string;
  methods: MfaMethod[];
  /** Only during TOTP enrolment. */
  otpauthUrl?: string | null;
  totpSecret?: string | null;
}

export interface UserProfile {
  id: string;
  username: string;
  email: string;
  role: string;
  twoFactorEnabled: boolean;
  avatarUrl: string | null;
  createdAt: string;
}

export interface SessionResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  user: UserProfile;
}

export interface ForgotPasswordResponse {
  challengeId: string;
  message: string;
}

/**
 * Login, 2FA, sessions and password reset against identity-service.
 *
 * Session model: a short-lived access token in memory (see TokenService) and a long-lived
 * refresh token in an HttpOnly cookie the app never sees. The browser sends the cookie only to
 * /api/auth (cookie path) and only from our own pages (SameSite=Strict).
 */
@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly api = API_CONFIG.apiUrl;
  private refreshInFlight$: Observable<SessionResponse> | null = null;

  /** The signed-in user, or null. */
  readonly user = signal<UserProfile | null>(null);

  constructor(
    private http: HttpClient,
    private tokens: TokenService,
  ) {}

  register(username: string, email: string, password: string): Observable<UserProfile> {
    return this.http.post<UserProfile>(`${this.api}/auth/register`, { username, email, password });
  }

  /** Step 1: username or email + password. */
  login(login: string, password: string): Observable<ChallengeResponse> {
    return this.http.post<ChallengeResponse>(`${this.api}/auth/login`, { login, password });
  }

  /** Step 1 alternative: a Google ID token instead of the password. */
  loginWithGoogle(idToken: string): Observable<ChallengeResponse> {
    return this.http.post<ChallengeResponse>(`${this.api}/auth/google`, { idToken });
  }

  sendEmailCode(challengeId: string): Observable<{ message: string }> {
    return this.http.post<{ message: string }>(`${this.api}/auth/login/email-code`, { challengeId });
  }

  /** Step 2: the second factor. Starts the session on success. */
  verify(challengeId: string, method: MfaMethod, code: string): Observable<SessionResponse> {
    return this.http
      .post<SessionResponse>(`${this.api}/auth/login/verify`, { challengeId, method, code })
      .pipe(tap((session) => this.startSession(session)));
  }

  /**
   * Gets a new access token with the refresh cookie. Parallel callers share one request: the
   * server rotates the refresh token on every use and treats a second use of the old one as
   * theft, so two refreshes racing each other would log the user out.
   */
  refresh(): Observable<SessionResponse> {
    if (!this.refreshInFlight$) {
      this.refreshInFlight$ = this.http.post<SessionResponse>(`${this.api}/auth/refresh`, {}).pipe(
        tap((session) => this.startSession(session)),
        catchError((error) => {
          this.endSession();
          return throwError(() => error);
        }),
        finalize(() => (this.refreshInFlight$ = null)),
        shareReplay(1),
      );
    }
    return this.refreshInFlight$;
  }

  /** Called once at startup: a page reload keeps the user signed in if the cookie is still valid. */
  restoreSession(): Promise<void> {
    return firstValueFrom(
      this.refresh().pipe(
        map(() => undefined),
        catchError(() => of(undefined)),
      ),
    );
  }

  logout(): Observable<void> {
    return this.http.post<void>(`${this.api}/auth/logout`, {}).pipe(
      catchError(() => of(undefined)),
      finalize(() => this.endSession()),
    );
  }

  forgotPassword(email: string): Observable<ForgotPasswordResponse> {
    return this.http.post<ForgotPasswordResponse>(`${this.api}/auth/password/forgot`, { email });
  }

  resetPassword(challengeId: string, code: string, newPassword: string): Observable<{ message: string }> {
    return this.http.post<{ message: string }>(`${this.api}/auth/password/reset`, {
      challengeId,
      code,
      newPassword,
    });
  }

  /**
   * Step-up: proves the second factor again right now (a TOTP code) and swaps in the new
   * access token, whose mfa_at is now. banking-core asks for this before large withdrawals.
   */
  stepUp(code: string): Observable<void> {
    return this.http.post<{ accessToken: string; expiresIn: number }>(`${this.api}/users/me/step-up`, { code }).pipe(
      tap((response) => this.tokens.saveToken(response.accessToken)),
      map(() => undefined),
    );
  }

  getToken(): string | null {
    return this.tokens.getToken();
  }

  isLoggedIn(): boolean {
    return this.tokens.getToken() !== null;
  }

  isAdmin(): boolean {
    return this.user()?.role === 'ADMIN';
  }

  isStaff(): boolean {
    return this.isAdmin() || this.user()?.role === 'FINANCE';
  }

  /** The first page after signing in. */
  homePage(): string {
    return this.isStaff() ? '/admin/operations' : '/dashboard';
  }

  private startSession(session: SessionResponse): void {
    this.tokens.saveToken(session.accessToken);
    this.user.set(session.user);
  }

  private endSession(): void {
    this.tokens.clearToken();
    this.user.set(null);
  }
}
