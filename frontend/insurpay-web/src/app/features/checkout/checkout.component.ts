import { CommonModule } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { AuthService } from '../../core/auth/auth.service';
import {
  CheckoutApiService,
  CheckoutResponse,
  ProductType,
  QuoteResponse
} from '../../core/services/checkout-api.service';

@Component({
  selector: 'app-checkout',
  standalone: true,
  imports: [CommonModule, ReactiveFormsModule],
  changeDetection: ChangeDetectionStrategy.OnPush,
  templateUrl: './checkout.component.html',
  styleUrl: './checkout.component.scss'
})
export class CheckoutComponent {
  private readonly fb = inject(FormBuilder);
  private readonly api = inject(CheckoutApiService);
  readonly auth = inject(AuthService);

  readonly products: ProductType[] = ['HEALTH', 'AUTO', 'TRAVEL'];
  readonly quote = signal<QuoteResponse | null>(null);
  readonly checkoutResult = signal<CheckoutResponse | null>(null);
  readonly drillOutput = signal<string | null>(null);
  readonly phase2LabOutput = signal<string | null>(null);
  readonly errorMessage = signal<string | null>(null);
  readonly loading = signal(false);

  readonly form = this.fb.nonNullable.group({
    productType: ['HEALTH' as ProductType, Validators.required],
    coverageAmount: [50000, [Validators.required, Validators.min(1000), Validators.max(1000000)]],
    applicantAge: [30, [Validators.required, Validators.min(18), Validators.max(99)]],
    promoCode: ['DISCOVER20']
  });

  onCalculateQuote(): void {
    if (this.form.invalid) {
      return;
    }
    this.loading.set(true);
    this.errorMessage.set(null);

    this.api.calculateQuote(this.form.getRawValue()).subscribe({
      next: (res) => {
        this.quote.set(res);
        this.loading.set(false);
      },
      error: (err) => this.handleHttpError(err)
    });
  }

  onSubmitCheckout(): void {
    if (this.form.invalid) {
      return;
    }
    this.loading.set(true);
    this.errorMessage.set(null);

    const raw = this.form.getRawValue();
    this.api.submitCheckout({
      ...raw,
      quoteId: this.quote()?.quoteId
    }).subscribe({
      next: (res) => {
        this.checkoutResult.set(res);
        this.loading.set(false);
      },
      error: (err) => this.handleHttpError(err)
    });
  }

  onTestAdminRbac(): void {
    this.drillOutput.set(null);
    this.errorMessage.set(null);
    this.api.checkAdminHealth().subscribe({
      next: (res) => this.drillOutput.set(`Admin RBAC OK: ${JSON.stringify(res)}`),
      error: (err) => this.handleHttpError(err)
    });
  }

  onRunParallelRefreshDrill(): void {
    this.drillOutput.set('Firing 3 parallel API calls...');
    this.errorMessage.set(null);
    this.api.runParallelRefreshDrill(this.form.getRawValue()).subscribe({
      next: ([q1, me, q2]) => {
        this.drillOutput.set(
          `Parallel drill succeeded (3/3): user=${me.username}, quote1=${q1.totalPremium}, quote2=${q2.totalPremium}`
        );
      },
      error: (err) => this.handleHttpError(err)
    });
  }

  onRunPromoRace(): void {
    this.phase2LabOutput.set('Running 20 threads competing for 5 promo quotas (@Version + @Retryable)...');
    this.errorMessage.set(null);
    this.api.runPromoRace(5, 20).subscribe({
      next: (res) => this.phase2LabOutput.set(JSON.stringify(res, null, 2)),
      error: (err) => this.handleHttpError(err)
    });
  }

  onRunPdfBurst(): void {
    this.phase2LabOutput.set('Submitting 10 PDF jobs to CallerRunsPolicy pool (0 drops expected)...');
    this.errorMessage.set(null);
    this.api.runPdfBurst(10).subscribe({
      next: (res) => this.phase2LabOutput.set(JSON.stringify(res, null, 2)),
      error: (err) => this.handleHttpError(err)
    });
  }

  onExplainPolicies(): void {
    this.phase2LabOutput.set('Running EXPLAIN (ANALYZE, BUFFERS) with composite B-Tree index...');
    this.errorMessage.set(null);
    this.api.explainPoliciesQuery().subscribe({
      next: (res) => this.phase2LabOutput.set(JSON.stringify(res, null, 2)),
      error: (err) => this.handleHttpError(err)
    });
  }

  onRunCatalogStampede(): void {
    this.phase2LabOutput.set('Evicting Redis and firing 15 concurrent catalog requests (1 DB hit expected)...');
    this.errorMessage.set(null);
    this.api.runCatalogStampede(15).subscribe({
      next: (res) => this.phase2LabOutput.set(JSON.stringify(res, null, 2)),
      error: (err) => this.handleHttpError(err)
    });
  }

  private handleHttpError(err: unknown): void {
    this.loading.set(false);
    if (err instanceof HttpErrorResponse) {
      this.errorMessage.set(`HTTP ${err.status}: ${JSON.stringify(err.error) || err.message}`);
      return;
    }
    this.errorMessage.set(err instanceof Error ? err.message : 'Unexpected error');
  }
}
