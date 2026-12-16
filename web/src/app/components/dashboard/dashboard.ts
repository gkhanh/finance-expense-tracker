import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, OnInit, inject } from '@angular/core';
import { RouterModule } from '@angular/router';
import { forkJoin } from 'rxjs';
import { apiErrorMessage } from '../../services/api-error';
import { AuthService } from '../../services/auth';
import { formatVnd } from '../../services/banking.service';
import { DashboardSummary, DataService, TrendPoint } from '../../services/data';
import { UserService } from '../../services/user.service';
import { SidebarComponent } from '../shared/sidebar';

interface Slice {
  name: string;
  value: number;
  percentage: number;
  /** Where the slice starts on the ring, in percent. */
  start: number;
}

const COLORS = ['#3b82f6', '#10b981', '#f59e0b', '#ef4444', '#8b5cf6', '#ec4899', '#14b8a6', '#94a3b8'];

/** Overview: what came in, what went out, and where it went. */
@Component({
  selector: 'app-dashboard',
  standalone: true,
  imports: [DatePipe, DecimalPipe, RouterModule, SidebarComponent],
  templateUrl: './dashboard.html',
  styleUrls: ['./dashboard.css', './charts.css', '../shared/page.css', '../shared/records.css'],
})
export class DashboardComponent implements OnInit {
  private readonly auth = inject(AuthService);
  private readonly users = inject(UserService);
  private readonly data = inject(DataService);

  readonly user = this.auth.user;
  readonly formatVnd = formatVnd;
  avatarFailed = false;

  summary: DashboardSummary | null = null;
  trend: TrendPoint[] = [];
  slices: Slice[] = [];
  /** The chart goes from minus this many percent to plus this many. */
  range = 100;
  hoveredPoint: TrendPoint | null = null;
  hoveredSlice: Slice | null = null;
  error = '';

  ngOnInit(): void {
    // The session already carries the profile; reload it so changes made elsewhere show up.
    this.users.getCurrentUser().subscribe({
      next: (profile) => this.user.set(profile),
      error: () => {
        // The interceptor already sends the user to /login if the session is gone.
      },
    });
    this.load();
  }

  load(): void {
    this.error = '';
    forkJoin([this.data.getDashboardSummary(), this.data.getTrend(), this.data.getCategoryBreakdown()]).subscribe({
      next: ([summary, trend, categories]) => {
        this.summary = summary;
        this.trend = trend;
        const highest = Math.max(100, ...trend.flatMap((p) => [Math.abs(p.incomeTrend), Math.abs(p.expenseTrend)]));
        this.range = Math.ceil(highest / 10) * 10;
        const total = categories.reduce((sum, c) => sum + c.amount, 0);
        let start = 0;
        this.slices = categories.map((c) => {
          const slice = { name: c.category, value: c.amount, percentage: (c.amount / total) * 100, start };
          start += slice.percentage;
          return slice;
        });
      },
      error: (error) => (this.error = apiErrorMessage(error, 'Could not load your overview.')),
    });
  }

  initial(): string {
    return (this.user()?.username ?? '?').charAt(0).toUpperCase();
  }

  color(index: number): string {
    return COLORS[index % COLORS.length];
  }

  abs(value: number): number {
    return Math.abs(value);
  }

  /** Position in percent of the chart's width and height. */
  x(index: number): number {
    return (index / Math.max(this.trend.length - 1, 1)) * 100;
  }

  y(percent: number): number {
    return 50 - (percent / this.range) * 50;
  }

  line(kind: 'incomeTrend' | 'expenseTrend'): string {
    return this.trend.map((p, i) => `${i === 0 ? 'M' : 'L'} ${this.x(i)},${this.y(p[kind])}`).join(' ');
  }
}
