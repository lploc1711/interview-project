import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { AuthService } from '../../core/auth/auth.service';

@Component({
  selector: 'app-auth-callback',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <main style="max-width: 520px; margin: 4rem auto; padding: 2rem; background: #fff; border-radius: 12px;">
      <h2>Completing OIDC PKCE Sign-In...</h2>
      @if (error()) {
        <p style="color: #b91c1c;">{{ error() }}</p>
      } @else {
        <p>Exchanging authorization code with Keycloak.</p>
      }
    </main>
  `
})
export class AuthCallbackComponent implements OnInit {
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly authService = inject(AuthService);

  readonly error = signal<string | null>(null);

  ngOnInit(): void {
    const code = this.route.snapshot.queryParamMap.get('code');
    const authErr = this.route.snapshot.queryParamMap.get('error');

    if (authErr) {
      this.error.set(`Keycloak returned error: ${authErr}`);
      return;
    }
    if (!code) {
      this.error.set('Missing authorization code in callback URL.');
      return;
    }

    this.authService.handleCallback(code).subscribe({
      next: () => void this.router.navigateByUrl('/'),
      error: (err: unknown) => {
        this.error.set(err instanceof Error ? err.message : 'Token exchange failed');
      }
    });
  }
}
