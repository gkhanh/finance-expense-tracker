import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { SESSION } from '../../testing/fixtures';
import { DashboardComponent } from './dashboard';

const SUMMARY = { currency: 'VND', netBalance: 37_954_999, month: '2026-12', monthlyIncome: 25_000_000,
  incomeTrend: 25, monthlyExpense: 3_045_001, expenseTrend: -23.87 };
const FLAT = { income: 0, incomeTrend: 0, expense: 0, expenseTrend: 0 };

describe('DashboardComponent', () => {
  let fixture: ComponentFixture<DashboardComponent>;
  let http: HttpTestingController;
  const page = () => fixture.nativeElement as HTMLElement;
  const text = () => (page().textContent ?? '').replace(/\s+/g, ' ');

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [DashboardComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        // Google sign-in needs Google's SDK in a real browser; unit tests use a stub.
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(DashboardComponent);
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    http.expectOne('/api/users/me').flush(SESSION.user);
  });

  async function answer(summary: object, trend: object[], breakdown: object[]): Promise<void> {
    http.expectOne('/api/reports/summary').flush(summary);
    http.expectOne('/api/reports/trend').flush(trend);
    http.expectOne('/api/reports/breakdown').flush(breakdown);
    await fixture.whenStable();
    fixture.detectChanges();
  }

  it('shows the totals, the trends and where the money went', async () => {
    await answer(SUMMARY, [{ month: '2026-11', ...FLAT }, { month: '2026-12', ...FLAT, expenseTrend: -50 }],
      [{ category: 'Rent', amount: 3_000_000 }, { category: 'Food', amount: 1_000_000 }]);

    expect(text()).toContain('Hello, alice');
    expect(text()).toContain('37.954.999 ₫');
    expect(text()).toContain('Monthly Income (Dec)');
    expect(text()).toContain('▲ 25% vs last month');
    expect(text()).toContain('▼ 23.9% vs last month');
    expect(text()).toContain('75%');
    expect(page().querySelectorAll('.donut-segment').length).toBe(2);
    expect(fixture.componentInstance.line('expenseTrend')).toBe('M 0,50 L 100,75');
  });

  it('spending less is green, spending more is red', async () => {
    await answer({ ...SUMMARY, expenseTrend: 40 }, [], []);
    expect([...page().querySelectorAll('.trend.negative')].map((e) => e.textContent)).toEqual([expect.stringContaining('40%')]);
  });

  it('a very large growth still fits in the chart', async () => {
    await answer(SUMMARY, [{ month: '2026-12', ...FLAT, incomeTrend: 734 }], []);
    expect(fixture.componentInstance.range).toBe(740);
    expect(fixture.componentInstance.y(734)).toBeGreaterThanOrEqual(0);
  });

  it('a new user sees zeros and a hint', async () => {
    await answer({ ...SUMMARY, netBalance: 0, monthlyIncome: 0, incomeTrend: 0, monthlyExpense: 0, expenseTrend: 0 }, [], []);
    expect(text()).toContain('No change vs last month');
    expect(text()).toContain('Add your first expense');
  });

  it('says so when the reports cannot be loaded', async () => {
    http.expectOne('/api/reports/trend');
    http.expectOne('/api/reports/breakdown');
    http.expectOne('/api/reports/summary').flush({}, { status: 500, statusText: 'Error' });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(text()).toContain('Could not load your overview.');
  });
});
