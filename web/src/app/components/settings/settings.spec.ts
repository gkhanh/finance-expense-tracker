import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { AuthService } from '../../services/auth';
import { SESSION } from '../../testing/fixtures';
import { SettingsComponent } from './settings';

describe('SettingsComponent: close account', () => {
  let fixture: ComponentFixture<SettingsComponent>;
  let http: HttpTestingController;
  const page = () => fixture.nativeElement as HTMLElement;
  const closure = () => http.expectOne('/api/accounts/me/closure');

  async function open(role = 'CUSTOMER') {
    await TestBed.configureTestingModule({
      imports: [SettingsComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
      ],
    }).compileComponents();
    TestBed.inject(AuthService).user.set({ ...SESSION.user, role });
    fixture = TestBed.createComponent(SettingsComponent);
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  }

  it('needs the username typed out', async () => {
    await open();
    expect(page().querySelector<HTMLButtonElement>('.close-account button')!.disabled).toBe(true);

    fixture.componentInstance.confirmUsername = 'bob';
    fixture.componentInstance.closeAccount();

    http.expectNone('/api/accounts/me/closure');
  });

  it('asks for a fresh code, sends the same request again, then signs out', async () => {
    await open();
    const navigate = vi.spyOn(TestBed.inject(Router), 'navigate').mockResolvedValue(true);
    fixture.componentInstance.confirmUsername = 'alice';
    fixture.componentInstance.closeAccount();
    const first = closure();
    first.flush({ code: 'step_up_required' }, { status: 403, statusText: 'Forbidden' });
    fixture.detectChanges();
    expect(page().querySelector('#close-code')).not.toBeNull();

    fixture.componentInstance.code = '123456';
    fixture.componentInstance.confirmStepUp();
    http.expectOne('/api/users/me/step-up').flush({ accessToken: 'fresh', expiresIn: 900 });
    const second = closure();
    expect(second.request.headers.get('Idempotency-Key')).toBe(first.request.headers.get('Idempotency-Key'));
    second.flush({ status: 'CLOSED' });
    http.expectOne('/api/auth/logout').flush(null);

    expect(navigate).toHaveBeenCalledWith(['/login'], { queryParams: { closed: 1 } });
  });

  it('explains why an account cannot be closed', async () => {
    await open();
    fixture.componentInstance.confirmUsername = 'alice';
    fixture.componentInstance.closeAccount();
    closure().flush({ code: 'balance_not_zero' }, { status: 422, statusText: 'Unprocessable' });
    fixture.detectChanges();

    expect(page().querySelector('.close-account [role=alert]')!.textContent).toContain('still money');
  });

  it('is not offered to staff, who have no wallet', async () => {
    await open('ADMIN');
    expect(page().querySelector('.close-account')).toBeNull();
  });
});
