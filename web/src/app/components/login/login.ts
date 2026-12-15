import { Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router, RouterModule } from '@angular/router';
import { GoogleSigninButtonModule, SocialAuthService, SocialUser } from '@abacritt/angularx-social-login';
import QRCode from 'qrcode';
import { Observable } from 'rxjs';
import { AuthService, ChallengeResponse, MfaMethod } from '../../services/auth';
import { AuthConfigService } from '../../services/auth-config';
import { apiErrorCode, apiErrorMessage } from '../../services/api-error';

type Step = 'credentials' | 'setup' | 'verify';

/**
 * Sign-in in two steps. Step 1 (password or Google) returns a challenge; step 2 completes it
 * with a TOTP code or an emailed code. Only the challenge id links the two steps.
 */
@Component({
  selector: 'app-login',
  standalone: true,
  imports: [FormsModule, RouterModule, GoogleSigninButtonModule],
  templateUrl: './login.html',
  styleUrls: ['./login.css'],
})
export class LoginComponent implements OnInit {
  private readonly auth = inject(AuthService);
  private readonly authConfig = inject(AuthConfigService);
  private readonly socialAuth = inject(SocialAuthService);
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  private readonly destroyRef = inject(DestroyRef);

  login = '';
  password = '';
  code = '';

  step: Step = 'credentials';
  method: MfaMethod = 'TOTP';
  challenge: ChallengeResponse | null = null;
  /** QR code of the otpauth URL, rendered in the browser: the TOTP secret never leaves the page. */
  qrCode: string | null = null;
  showSecret = false;

  googleEnabled = false;
  loading = false;
  errorMessage: string | null = null;
  infoMessage: string | null = null;

  ngOnInit(): void {
    const params = this.route.snapshot.queryParamMap;
    if (params.has('registered')) {
      this.infoMessage = 'Account created. Sign in to set up two-factor authentication.';
    } else if (params.has('reset')) {
      this.infoMessage = 'Password changed. Please sign in again.';
    } else if (params.has('closed')) {
      this.infoMessage = 'Your account is closed. Thank you for using Finance Tracker.';
    }
    this.authConfig.load().then((config) => (this.googleEnabled = !!config.googleClientId));
    this.socialAuth.authState.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((user: SocialUser | null) => {
      if (user?.idToken) {
        this.startChallenge(this.auth.loginWithGoogle(user.idToken));
      }
    });
  }

  onLogin(): void {
    this.startChallenge(this.auth.login(this.login.trim(), this.password));
  }

  sendEmailCode(): void {
    if (!this.challenge) {
      return;
    }
    this.loading = true;
    this.errorMessage = null;
    this.auth.sendEmailCode(this.challenge.challengeId).subscribe({
      next: (response) => {
        this.loading = false;
        this.method = 'EMAIL';
        this.code = '';
        this.infoMessage = response.message;
      },
      error: (error) => this.fail(error, 'Could not send the code. Please try again.'),
    });
  }

  useAuthenticator(): void {
    this.method = 'TOTP';
    this.code = '';
    this.infoMessage = null;
  }

  onVerify(): void {
    if (!this.challenge || !this.isValidCode()) {
      this.errorMessage = 'Enter the 6-digit code.';
      return;
    }
    this.loading = true;
    this.errorMessage = null;
    this.auth.verify(this.challenge.challengeId, this.method, this.code).subscribe({
      next: () => this.router.navigate([this.auth.homePage()]),
      error: (error) => {
        if (apiErrorCode(error) === 'invalid_challenge') {
          this.restart('This sign-in attempt expired or used all its attempts. Please sign in again.');
          return;
        }
        this.fail(error, 'The code is not correct.');
        this.code = '';
      },
    });
  }

  onCodeInput(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.code = input.value.replace(/\D/g, '').slice(0, 6);
    input.value = this.code;
    if (this.code.length > 0) {
      this.errorMessage = null;
    }
  }

  isValidCode(): boolean {
    return /^\d{6}$/.test(this.code);
  }

  restart(message: string | null = null): void {
    this.step = 'credentials';
    this.challenge = null;
    this.qrCode = null;
    this.code = '';
    this.loading = false;
    this.errorMessage = message;
    this.infoMessage = null;
  }

  private startChallenge(request: Observable<ChallengeResponse>): void {
    this.loading = true;
    this.errorMessage = null;
    this.infoMessage = null;
    request.subscribe({
      next: (challenge) => {
        this.password = ''; // not needed any more; do not keep it in memory
        this.challenge = challenge;
        this.method = 'TOTP';
        this.code = '';
        this.step = challenge.status === 'MFA_SETUP_REQUIRED' ? 'setup' : 'verify';
        if (challenge.otpauthUrl) {
          this.renderQrCode(challenge.otpauthUrl);
        }
        this.loading = false;
      },
      error: (error) => this.fail(error, 'Sign-in failed. Please try again.'),
    });
  }

  private async renderQrCode(otpauthUrl: string): Promise<void> {
    const svg = await QRCode.toString(otpauthUrl, { type: 'svg', margin: 1, width: 200 });
    this.qrCode = 'data:image/svg+xml;base64,' + btoa(svg);
  }

  private fail(error: unknown, fallback: string): void {
    this.loading = false;
    this.errorMessage = apiErrorMessage(error, fallback);
  }
}
