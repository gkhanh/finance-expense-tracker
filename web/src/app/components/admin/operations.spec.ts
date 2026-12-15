import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { AuthService } from '../../services/auth';
import { SESSION } from '../../testing/fixtures';
import { OperationsComponent } from './operations';

const ISSUE = {
  id: 'i1', businessDate: '2026-12-14', kind: 'MISSING_IN_LEDGER', bankAmount: 450000, ledgerAmount: null,
  details: 'Transfer from A to account 970400000001', occurredAt: '2026-12-14T05:00:00Z', status: 'OPEN',
};

describe('OperationsComponent', () => {
  let fixture: ComponentFixture<OperationsComponent>;
  let http: HttpTestingController;
  const page = () => fixture.nativeElement as HTMLElement;
  const issuesRequest = () => http.expectOne((r) => r.url === '/api/admin/recon/issues');

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [OperationsComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
      ],
    }).compileComponents();
    TestBed.inject(AuthService).user.set({ ...SESSION.user, role: 'FINANCE' });
    fixture = TestBed.createComponent(OperationsComponent);
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  async function settle() {
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function show(issues: unknown[]) {
    http.expectOne('/api/admin/recon/runs').flush([]);
    issuesRequest().flush(issues);
    http.expectOne('/api/admin/withdrawals/attention').flush([]);
    await settle();
  }

  it('shows the staff menu and asks for no customer data', async () => {
    await show([]);

    expect(page().textContent).toContain('The bank and the ledger agree');
    expect(page().querySelector('nav')!.textContent).toContain('Operations');
    expect(page().querySelector('nav')!.textContent).not.toContain('Send money');
    expect(page().querySelector('nav')!.textContent).not.toContain('Activity');
    http.verify(); // in particular no call to /api/notifications, which would be a 403
  });

  it('resolves an issue only with a note', async () => {
    await show([ISSUE]);
    const button = () => page().querySelector<HTMLButtonElement>('.issues button')!;
    expect(page().textContent).toContain('The bank moved money we did not book');
    expect(button().disabled).toBe(true);

    fixture.componentInstance.notes['i1'] = ' Sent back ';
    await settle();
    expect(button().disabled).toBe(false);
    button().click();
    const request = http.expectOne('/api/admin/recon/issues/i1/resolution');
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toEqual({ note: 'Sent back' });
    request.flush({ ...ISSUE, status: 'RESOLVED' });
    await settle();

    expect(page().querySelector('.issues')).toBeNull();
  });

  it('reconciles a day and reloads the differences', async () => {
    await show([]);

    fixture.componentInstance.day = '2026-12-14';
    fixture.componentInstance.reconcile();
    http.expectOne('/api/admin/recon/runs/2026-12-14').flush({ businessDate: '2026-12-14', differences: 1 });
    await show([ISSUE]);

    expect(page().querySelector('[role=status]')!.textContent).toContain('1 differences');
    expect(page().querySelectorAll('.issues tbody tr').length).toBe(1);
  });
});
