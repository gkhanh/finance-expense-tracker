import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { SESSION } from '../testing/fixtures';
import { AuthService } from './auth';
import { TokenService } from './token';

describe('AuthService', () => {
  let auth: AuthService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    auth = TestBed.inject(AuthService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('starts a session after the second factor', () => {
    auth.verify('challenge-1', 'TOTP', '123456').subscribe();

    const request = http.expectOne('/api/auth/login/verify');
    expect(request.request.body).toEqual({ challengeId: 'challenge-1', method: 'TOTP', code: '123456' });
    request.flush(SESSION);

    expect(auth.isLoggedIn()).toBe(true);
    expect(auth.user()?.username).toBe('alice');
  });

  it('keeps the access token in memory, never in web storage', () => {
    auth.verify('challenge-1', 'TOTP', '123456').subscribe();
    http.expectOne('/api/auth/login/verify').flush(SESSION);

    expect(TestBed.inject(TokenService).getToken()).toBe('access-1');
    expect(JSON.stringify({ ...sessionStorage })).not.toContain('access-1');
    expect(JSON.stringify({ ...localStorage })).not.toContain('access-1');
  });

  it('sends a single refresh request for parallel callers', () => {
    const results: string[] = [];
    auth.refresh().subscribe((session) => results.push(session.accessToken));
    auth.refresh().subscribe((session) => results.push(session.accessToken));
    auth.refresh().subscribe((session) => results.push(session.accessToken));

    // Two refreshes with the same cookie would look like token theft to the server.
    http.expectOne('/api/auth/refresh').flush({ ...SESSION, accessToken: 'access-2' });

    expect(results).toEqual(['access-2', 'access-2', 'access-2']);
    expect(auth.getToken()).toBe('access-2');
  });

  it('ends the session when the refresh fails', () => {
    auth.verify('challenge-1', 'TOTP', '123456').subscribe();
    http.expectOne('/api/auth/login/verify').flush(SESSION);

    auth.refresh().subscribe({ error: () => {} });
    http.expectOne('/api/auth/refresh').flush({ code: 'invalid_session' }, { status: 401, statusText: 'Unauthorized' });

    expect(auth.isLoggedIn()).toBe(false);
    expect(auth.user()).toBeNull();
  });

  it('allows a new refresh after the previous one finished', () => {
    auth.refresh().subscribe();
    http.expectOne('/api/auth/refresh').flush(SESSION);
    auth.refresh().subscribe();
    http.expectOne('/api/auth/refresh').flush(SESSION);
  });

  it('restoreSession resolves even without a valid cookie', async () => {
    const restored = auth.restoreSession();
    http.expectOne('/api/auth/refresh').flush({}, { status: 401, statusText: 'Unauthorized' });

    await expect(restored).resolves.toBeUndefined();
    expect(auth.isLoggedIn()).toBe(false);
  });

  it('logout clears the session even if the server call fails', () => {
    auth.verify('challenge-1', 'TOTP', '123456').subscribe();
    http.expectOne('/api/auth/login/verify').flush(SESSION);

    auth.logout().subscribe();
    http.expectOne('/api/auth/logout').flush({}, { status: 500, statusText: 'Server Error' });

    expect(auth.isLoggedIn()).toBe(false);
  });
});
