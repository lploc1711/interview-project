import { Routes } from '@angular/router';
import { AuthCallbackComponent } from './features/auth-callback/auth-callback.component';
import { CheckoutComponent } from './features/checkout/checkout.component';

export const routes: Routes = [
  { path: '', component: CheckoutComponent },
  { path: 'callback', component: AuthCallbackComponent },
  { path: '**', redirectTo: '' }
];
