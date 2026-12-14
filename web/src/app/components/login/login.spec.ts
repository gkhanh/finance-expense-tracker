import { CUSTOM_ELEMENTS_SCHEMA } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { FormsModule } from '@angular/forms';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterModule, provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { Subject } from 'rxjs';
import { SESSION } from '../../testing/fixtures';
import { LoginComponent } from './login';

describe('LoginComponent', () => {
  let component: LoginComponent;
  let fixture: ComponentFixture<LoginComponent>;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [LoginComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        // Google sign-in needs Google's SDK in a real browser; unit tests use a stub.
        { provide: SocialAuthService, useValue: { authState: new Subject(), signIn: () => Promise.resolve() } },
      ],
    })
      // Replace the Google button module so its element renders as an inert custom element.
      .overrideComponent(LoginComponent, {
        set: { imports: [FormsModule, RouterModule], schemas: [CUSTOM_ELEMENTS_SCHEMA] },
      })
      .compileComponents();

    fixture = TestBed.createComponent(LoginComponent);
    component = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    http.expectOne('/api/auth/config').flush({ googleClientId: null });
    await fixture.whenStable();
  });

  afterEach(() => http.verify());

  it('starts at the credentials step', () => {
    expect(component.step).toBe('credentials');
  });

  it('shows a locally rendered QR code during enrolment and forgets the password', async () => {
    component.login = 'alice';
    component.password = 'Str0ng!Passw0rd';
    component.onLogin();

    const request = http.expectOne('/api/auth/login');
    expect(request.request.body).toEqual({ login: 'alice', password: 'Str0ng!Passw0rd' });
    request.flush({
      status: 'MFA_SETUP_REQUIRED',
      challengeId: 'challenge-1',
      methods: ['TOTP', 'EMAIL'],
      otpauthUrl: 'otpauth://totp/Finance%20Tracker%3Aalice?secret=JBSWY3DPEHPK3PXP&issuer=Finance%20Tracker',
      totpSecret: 'JBSWY3DPEHPK3PXP',
    });
    await vi.waitFor(() => expect(component.qrCode).not.toBeNull());

    expect(component.step).toBe('setup');
    expect(component.password).toBe('');
    // The QR code is an inline SVG: the secret is never sent to a third-party QR service.
    expect(component.qrCode).toMatch(/^data:image\/svg\+xml;base64,/);
  });

  it('completes the challenge with the code and opens the dashboard', () => {
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    component.challenge = { status: 'MFA_REQUIRED', challengeId: 'challenge-1', methods: ['TOTP', 'EMAIL'] };
    component.step = 'verify';
    component.code = '123456';

    component.onVerify();
    const request = http.expectOne('/api/auth/login/verify');
    expect(request.request.body).toEqual({ challengeId: 'challenge-1', method: 'TOTP', code: '123456' });
    request.flush(SESSION);

    expect(navigate).toHaveBeenCalledWith(['/dashboard']);
  });

  it('switches to the emailed code', () => {
    component.challenge = { status: 'MFA_REQUIRED', challengeId: 'challenge-1', methods: ['TOTP', 'EMAIL'] };
    component.step = 'verify';

    component.sendEmailCode();
    expect(http.expectOne('/api/auth/login/email-code').request.body).toEqual({ challengeId: 'challenge-1' });
  });

  it('goes back to the first step when the challenge is dead', () => {
    component.challenge = { status: 'MFA_REQUIRED', challengeId: 'challenge-1', methods: ['TOTP', 'EMAIL'] };
    component.step = 'verify';
    component.code = '123456';

    component.onVerify();
    http.expectOne('/api/auth/login/verify').flush(
      { code: 'invalid_challenge', detail: 'expired' },
      { status: 401, statusText: 'Unauthorized' },
    );

    expect(component.step).toBe('credentials');
    expect(component.challenge).toBeNull();
    expect(component.errorMessage).toContain('expired');
  });

  it('shows the server message for wrong credentials', () => {
    component.login = 'alice';
    component.password = 'wrong';
    component.onLogin();
    http.expectOne('/api/auth/login').flush(
      { code: 'invalid_credentials', detail: 'Invalid username or password.' },
      { status: 401, statusText: 'Unauthorized' },
    );

    expect(component.errorMessage).toBe('Invalid username or password.');
    expect(component.step).toBe('credentials');
  });
});
