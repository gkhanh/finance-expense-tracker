import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { SocialAuthService } from '@abacritt/angularx-social-login';
import { vi } from 'vitest';
import { ExpenseListComponent } from './expense-list';

const record = (id: string) => ({ id, currency: 'VND', amount: 45_000, category: 'Food', description: 'Pho', date: '2026-12-10' });

describe('ExpenseListComponent', () => {
  let fixture: ComponentFixture<ExpenseListComponent>;
  let http: HttpTestingController;
  const page = () => fixture.nativeElement as HTMLElement;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [ExpenseListComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: SocialAuthService, useValue: { signOut: () => Promise.resolve() } },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(ExpenseListComponent);
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });
  afterEach(() => vi.restoreAllMocks());

  const list = (offset: string) => http.expectOne((r) => r.url === '/api/expenses' && r.params.get('offset') === offset);
  async function render() {
    await fixture.whenStable();
    fixture.detectChanges();
  }

  it('shows the expenses and loads the next page after them', async () => {
    list('0').flush({ items: [record('1'), record('2')], hasMore: true });
    await render();
    expect(page().textContent).toContain('Pho');
    expect(page().textContent?.replace(/\s/g, ' ')).toContain('45.000 ₫');

    page().querySelector<HTMLButtonElement>('.more')!.click();
    list('2').flush({ items: [record('3')], hasMore: false });
    await render();
    expect(page().querySelectorAll('tbody tr').length).toBe(3);
    expect(page().querySelector('.more')).toBeNull();
  });

  it('deletes only after a confirmation', async () => {
    list('0').flush({ items: [record('1'), record('2')], hasMore: false });
    await render();
    const confirm = vi.spyOn(window, 'confirm').mockReturnValue(false);
    page().querySelector<HTMLButtonElement>('.delete')!.click();
    http.expectNone((r) => r.method === 'DELETE');

    confirm.mockReturnValue(true);
    page().querySelector<HTMLButtonElement>('.delete')!.click();
    http.expectOne({ method: 'DELETE', url: '/api/expenses/1' }).flush(null);
    await render();
    expect(fixture.componentInstance.expenses.map((e) => e.id)).toEqual(['2']);
  });

  it('shows an empty state', async () => {
    list('0').flush({ items: [], hasMore: false });
    await render();
    expect(page().textContent).toContain('No expenses yet.');
  });
});
