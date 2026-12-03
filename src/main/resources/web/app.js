// REVATURE BANKING FRONTEND
// Follow one operation: quickActions -> clickAction -> moneyModal -> submitForm
// -> confirmMoney -> submitForm again -> api. The server checks and saves the result.

// 1. PAGE ELEMENTS AND TEMPORARY SCREEN DATA
'use strict';
// $ is our own querySelector shortcut, not a library.
// s is a CSS selector; root is the search container, defaulting to the whole document.
const $ = (s, root = document) => root.querySelector(s);
const app = $('#app'),
  modal = $('#modal');
// This is temporary browser memory: who signed in, what page is open, and loaded data.
// PostgreSQL, not this object, holds the official account balances.
// const keeps this variable pointing at the same object; properties such as state.page can change.
const state = {
  session: null,
  config: {},
  accounts: [],
  transactions: [],
  page: 'overview',
  tickets: [],
  ticketThread: null,
  authMode: 'login',
  authRole: 'CUSTOMER',
  destination: 'own',
  search: '',
  pageNumber: 0,
  customers: [],
  customerAccounts: [],
  selectedCustomer: null,
  reviewed: null,
  reviewTab: 'transactions',
  reviewData: [],
  allNotes: [],
  flags: [],
  warnings: [],
  filters: {},
  noteFilters: {},
  noteResults: [],
  suggestedTags: [],
};
// These small SVG drawings supply the icons used throughout the interface.
// 2. ICONS AND DISPLAY HELPERS
const paths = {
  grid: '<rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/>',
  wallet:
    '<path d="M20 8V5a2 2 0 0 0-2-2H6a3 3 0 0 0 0 6h14v11H6a3 3 0 0 1-3-3V6"/><path d="M20 12h-5v4h5M16 14h.01"/>',
  transfer: '<path d="M4 7h16m-4-4 4 4-4 4M20 17H4m4-4-4 4 4 4"/>',
  activity: '<path d="M3 12h4l3-8 4 16 3-8h4"/>',
  user: '<circle cx="12" cy="8" r="4"/><path d="M4 21v-2a8 8 0 0 1 16 0v2"/>',
  users:
    '<path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2M22 21v-2a4 4 0 0 0-3-3.87"/><circle cx="9" cy="7" r="4"/><path d="M16 3.13a4 4 0 0 1 0 7.75"/>',
  search: '<circle cx="10.5" cy="10.5" r="6.5"/><path d="m16 16 4.5 4.5"/>',
  bell: '<path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9M10 21h4"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  arrow: '<path d="M5 12h14m-5-5 5 5-5 5"/>',
  down: '<path d="M12 4v16m-6-6 6 6 6-6"/>',
  up: '<path d="M12 20V4m-6 6 6-6 6 6"/>',
  chevron: '<path d="m9 5 7 7-7 7"/>',
  shield: '<path d="m12 3 8 3v6c0 5-8 9-8 9s-8-4-8-9V6l8-3Z"/><path d="m8 12 3 3 5-6"/>',
  lock: '<rect x="5" y="10" width="14" height="11" rx="2"/><path d="M8 10V7a4 4 0 0 1 8 0v3M12 14v3"/>',
  logout: '<path d="M9 4H4v16h5m5-4 4-4-4-4M8 12h12"/>',
  help: '<circle cx="12" cy="12" r="9"/><path d="M9.1 9a3 3 0 0 1 5.8 1c0 2-3 2-3 4m.1 3h.01"/>',
  leaf: '<path d="M20 3c-1 7 2 12-5 16-5 3-11-1-10-6C6 7 13 9 20 3ZM4 21l11-10"/>',
  bank: '<path d="m3 8 9-5 9 5v2H3V8ZM5 10v8m5-8v8m4-8v8m5-8v8M3 21h18M2 18h20"/>',
  check: '<circle cx="12" cy="12" r="9"/><path d="m7 12 3 3 7-7"/>',
  x: '<path d="m6 6 12 12M6 18 18 6"/>',
  alert: '<path d="M10.3 4.4 2 19h20L13.7 4.4a2 2 0 0 0-3.4 0ZM12 9v4m0 3h.01"/>',
  eye: '<path d="M2 12s4-7 10-7 10 7 10 7-4 7-10 7S2 12 2 12Z"/><circle cx="12" cy="12" r="3"/>',
  download: '<path d="M4 16v5h16v-5M12 3v12m-5-5 5 5 5-5"/>',
  note: '<path d="M14 3H4v18h16V9l-6-6Zm0 0v6h6M8 13h8m-8 4h5"/>',
  flag: '<path d="M4 22V3m0 1c6-5 10 5 16 0v12c-6 5-10-5-16 0"/>',
  menu: '<path d="M4 6h16M4 12h16M4 18h16"/>',
  calendar: '<rect x="3" y="5" width="18" height="16" rx="2"/><path d="M16 3v4M8 3v4M3 11h18"/>',
};
const icon = (name, small = false) =>
  `<svg class="icon${small ? ' sm' : ''}" viewBox="0 0 24 24" aria-hidden="true">${paths[name] || paths.wallet}</svg>`;
// Turn special characters into safe text before placing user data inside HTML.
const esc = (v) =>
  String(v ?? '').replace(
    /[&<>"']/g,
    (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c],
  );
const money = (v) => {
  const raw = String(v || '0'),
    negative = raw.startsWith('-');
  const [whole, fraction = ''] = raw.replace(/^-/, '').split('.');
  return `${negative ? '−' : ''}$${BigInt(whole || '0').toLocaleString('en-US')}.${fraction.padEnd(2, '0').slice(0, 2)}`;
};
const label = (v) =>
  String(v || '')
    .toLowerCase()
    .replaceAll('_', ' ')
    .replace(/\b\w/g, (c) => c.toUpperCase());
const short = (id) => String(id).padStart(4, '0');
const initials = (name) =>
  String(name)
    .split(' ')
    .filter(Boolean)
    .slice(0, 2)
    .map((s) => s[0])
    .join('')
    .toUpperCase();
const stamp = (date) =>
  new Date(date).toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric' });
// Add money as whole cents with BigInt so decimal rounding does not change the total.
const cents = (value) => {
  const [whole, fraction = ''] = String(value).split('.');
  return BigInt(whole || '0') * 100n + BigInt(fraction.padEnd(2, '0').slice(0, 2));
};
const sum = (values) => {
  const total = values.reduce((n, v) => n + cents(v), 0n);
  return `${total / 100n}.${String(total % 100n).padStart(2, '0')}`;
};
const isIn = (tx) => ['DEPOSIT', 'TRANSFER_IN', 'WIRE_IN'].includes(tx.type);
const activeAccounts = () => state.accounts.filter((a) => a.status === 'ACTIVE');
const isEmployee = () => state.session?.role === 'EMPLOYEE';
function requestId() {
  return crypto.randomUUID
    ? crypto.randomUUID()
    : '10000000-1000-4000-8000-100000000000'.replace(/[018]/g, (c) =>
        (c ^ (crypto.getRandomValues(new Uint8Array(1))[0] & (15 >> (c / 4)))).toString(16),
      );
}
// Keep the HTTP status with the message so callers can recognize an expired session.
class ApiError extends Error {
  constructor(message, status) {
    super(message);
    this.status = status;
  }
}
// One helper talks to the Java backend. Other functions call it instead of repeating fetch.
// The cookie identifies the session; the CSRF token helps reject unwanted outside requests.
// A request ID lets the server recognize retries during this browser session.
// 3. BACKEND REQUESTS
// path selects the endpoint, body holds submitted values, and key identifies a retryable request.
async function api(path, body, key) {
  const options = { credentials: 'same-origin', headers: { Accept: 'application/json' } };
  if (body !== undefined) {
    // Convert the JavaScript object to JSON text for a request that changes data.
    options.method = 'POST';
    options.body = JSON.stringify(body);
    options.headers['Content-Type'] = 'application/json';
    if (state.session) options.headers['X-CSRF-Token'] = state.session.csrfToken;
    options.headers['Idempotency-Key'] = key || requestId();
  }
  let response;
  try {
    response = await fetch(`/api${path}`, options);
  } catch {
    throw new ApiError(
      body
        ? 'We could not confirm this request. Check activity before repeating a payment. Retrying this form uses the same request ID.'
        : 'Unable to connect. Check your connection and try again.',
      0,
    );
  }
  const result = await response.json();
  if (!response.ok) {
    if (response.status === 401 && state.session && !['/login', '/demo'].includes(path)) {
      state.session = null;
      closeModal();
      renderAuth();
      toast('Your session ended. Please sign in again.', true);
    }
    throw new ApiError(result.error || 'Something went wrong. Please try again.', response.status);
  }
  for (const warning of result.warnings || []) {
    if (!state.warnings.includes(warning)) state.warnings.push(warning);
  }
  return result.value;
}
// 4. REUSABLE PAGE PIECES: fields, messages, icons, and dialogs
function query(data) {
  return new URLSearchParams(
    Object.entries(data).filter(([, v]) => v !== '' && v !== null && v !== undefined),
  ).toString();
}
function toast(message, error = false) {
  const item = document.createElement('div');
  item.className = `toast${error ? ' error' : ''}`;
  item.setAttribute('role', error ? 'alert' : 'status');
  item.innerHTML = `${icon(error ? 'alert' : 'check')}<span>${esc(message)}</span><button class="icon-btn" aria-label="Dismiss message">${icon('x', true)}</button>`;
  $('button', item).onclick = () => item.remove();
  $('#toasts').append(item);
  if (!error) setTimeout(() => item.remove(), 6500);
}
function brand() {
  return '<div class="brand"><span class="brand-mark">r.</span><div><span class="brand-name">revature</span><span class="brand-sub">Banking, simply.</span></div></div>';
}
function empty(title, description, button = '', symbol = 'wallet') {
  return `<div class="empty-state"><span>${icon(symbol)}</span><h3>${esc(title)}</h3><p>${esc(description)}</p>${button}</div>`;
}
function notice(text, info = false) {
  return `<div class="notice${info ? ' info' : ''}" role="status">${icon(info ? 'shield' : 'alert')}<span>${esc(text)}</span></div>`;
}
function field(name, title, type = 'text', placeholder = '', extra = '') {
  return `<div class="field"><label for="${name}">${title}</label><input id="${name}" name="${name}" type="${type}" placeholder="${esc(placeholder)}" ${extra}></div>`;
}
function options(accounts, selected, exclude) {
  return accounts
    .filter((a) => a.id !== exclude)
    .map(
      (a) =>
        `<option value="${esc(a.id)}" ${a.id === selected ? 'selected' : ''}>${label(a.type)} • ${short(a.id)} — ${money(a.balance)}</option>`,
    )
    .join('');
}
function accountSelect(
  accounts = activeAccounts(),
  name = 'accountId',
  title = 'Account',
  selected,
) {
  return `<div class="field"><label for="${name}">${title}</label><select id="${name}" name="${name}" required>${options(accounts, selected)}</select></div>`;
}
function amountField() {
  return '<div class="field"><label for="amount">Amount <span>· USD</span></label><div class="money-field"><span>$</span><input id="amount" name="amount" inputmode="decimal" placeholder="0.00" pattern="[0-9]+(\\.[0-9]{1,2})?" maxlength="20" required autocomplete="off" aria-describedby="amount-hint"></div><small id="amount-hint">Enter a positive amount, with up to two decimal places.</small></div>';
}
function modalTop(title, description, symbol = '') {
  return `${symbol ? `<div class="modal-icon">${icon(symbol)}</div>` : ''}<div class="modal-top"><div><h2 id="modal-title">${esc(title)}</h2><p>${esc(description)}</p></div><button class="icon-btn" data-action="close-modal" aria-label="Close dialog">${icon('x', true)}</button></div>`;
}
function openModal(html) {
  modal.innerHTML = html;
  if (!modal.open) modal.showModal();
}
function closeModal() {
  if (modal.open) modal.close();
  modal.innerHTML = '';
}
// Draw either the sign-in form or the registration form.
// 5. SIGN-IN, NAVIGATION, AND CHOOSING A PAGE
const newPasswordField = 'required minlength="12" maxlength="128" autocomplete="new-password"';
let resetToken = null;

function passwordFields() {
  return field('newPassword', 'New password', 'password', '12–128 characters', newPasswordField)
    + field('confirmPassword', 'Confirm new password', 'password', '', newPasswordField);
}

function renderRecovery() {
  const reset = state.authMode === 'reset';
  const title = reset ? 'Set a new password' : 'Forgot your password?';
  document.title = title + ' — Revature';
  app.innerHTML = `<main class="auth-form-side recovery"><div class="auth-form">
    <h1>${title}</h1>
    ${reset ? '' : '<p class="muted">Enter the email address on your customer account.</p>'}
    <form data-form="${reset ? 'reset-password' : 'forgot-password'}">
      ${reset ? passwordFields() : field('email', 'Email address', 'email', '', 'required maxlength="254" autocomplete="email"')}
      <div class="form-error" role="alert"></div>
      <button class="btn primary full">${reset ? 'Reset password' : 'Send reset link'}</button>
    </form>
    <p class="auth-switch"><button class="link-button" data-action="auth-mode" data-value="login">Back to sign in</button></p>
  </div></main>`;
}

function renderAuth() {
  if (['forgot', 'reset'].includes(state.authMode)) {
    renderRecovery();
    return;
  }
  document.title = 'Revature — Welcome home';
  const register = state.authMode === 'register';
  app.innerHTML = `<main class="auth"><section class="auth-visual" aria-label="Revature Banking"><div class="auth-orbit"></div>${brand()}<svg class="auth-art" viewBox="0 0 440 290" aria-hidden="true"><defs><linearGradient id="card" x1="0" x2="1" y1="0" y2="1"><stop stop-color="#e1edc7"/><stop offset="1" stop-color="#b5cc9c"/></linearGradient></defs><circle cx="225" cy="147" r="119" fill="none" stroke="#52715a" stroke-dasharray="3 8"/><circle cx="225" cy="147" r="89" fill="none" stroke="#3e604b"/><g transform="translate(95 70) rotate(-12 120 80)"><rect x="0" y="0" width="250" height="155" rx="16" fill="#102f27" stroke="#49634a"/></g><g transform="translate(78 60) rotate(9 140 90)"><rect x="0" y="0" width="270" height="166" rx="16" fill="url(#card)"/><text x="22" y="37" fill="#315b3a" font-family="Arial,sans-serif" font-size="19" font-weight="600">revature</text><path d="M224 26v16m-5-12v8m10-12v16" stroke="#709364" stroke-width="2" fill="none"/><rect x="22" y="66" width="31" height="24" rx="5" fill="#a7bc89"/><path d="M22 74h31m-31 8h31m-16-16v24" stroke="#799566" stroke-width=".8"/><text x="22" y="126" fill="#547348" font-family="Arial,sans-serif" font-size="14" letter-spacing="4">•••• •••• •••• 2048</text><text x="22" y="148" fill="#6f8a5d" font-family="Arial,sans-serif" font-size="8" letter-spacing="2">A CLEARER KIND OF BANKING</text></g><circle cx="345" cy="214" r="27" fill="#e0edca"/><path d="m334 214 7 7 14-16" fill="none" stroke="#507448" stroke-width="2.5"/><circle cx="75" cy="64" r="6" fill="#89a76e"/><circle cx="376" cy="91" r="3" fill="#b9d694"/></svg><div class="auth-copy"><div class="eyebrow">A little more clarity. A lot more possibility.</div><h1>Your money.<br>Your rhythm.<br><em>Your next chapter.</em></h1><p>Make room for what matters. A simpler way to manage your everyday finances, all in one place.</p></div><div class="auth-foot">${icon('shield', true)} Thoughtful banking. Built around you.</div></section><section class="auth-form-side"><div class="auth-topnote">${icon('lock')} Protected sign-in</div><div class="auth-form ${register ? 'register' : ''}"><div class="eyebrow">${register ? 'Your next chapter starts here' : 'A clearer view of your money'}</div><h1>${register ? 'Make yourself at home.' : 'Welcome back.'}</h1><p class="muted">${register ? 'Create your personal banking profile in a few simple steps.' : 'Good to see you again. Sign in to your Revature account.'}</p>${!register ? `<div class="segment" aria-label="Sign-in role"><button data-action="auth-role" data-value="CUSTOMER" class="${state.authRole === 'CUSTOMER' ? 'selected' : ''}">Personal banking</button><button data-action="auth-role" data-value="EMPLOYEE" class="${state.authRole === 'EMPLOYEE' ? 'selected' : ''}">Employee access</button></div>` : ''}<form data-form="${register ? 'register' : 'login'}">${register ? `<div class="register-fields">${field('name', 'Full name', 'text', 'Alex Morgan', 'required maxlength="100" autocomplete="name"')}${field('username', 'Username', 'text', 'alex.morgan', 'required minlength="3" maxlength="50" pattern="[A-Za-z0-9_.\\-]{3,50}" autocomplete="username"')}${field('email', 'Email address', 'email', 'alex@example.com', 'required maxlength="254" autocomplete="email"')}</div>` : field('username', 'Username', 'text', 'Enter your username', 'required autocomplete="username" maxlength="50"')}<div class="field"><label for="password">Password</label><div class="password-wrap"><input id="password" name="password" type="password" placeholder="${register ? 'Create a strong password' : 'Enter your password'}" required ${register ? 'minlength="12"' : ''} maxlength="128" autocomplete="${register ? 'new-password' : 'current-password'}"><button type="button" class="password-toggle" data-action="toggle-password" aria-label="Show password">${icon('eye', true)}</button></div>${register ? '<small>Use 12–128 characters. Longer is stronger.</small>' : ''}</div><div class="form-error" role="alert"></div><button class="btn primary full" type="submit">${register ? 'Create your account' : 'Sign in to your account'} ${icon('arrow', true)}</button></form>${!register && state.authRole === 'CUSTOMER' && state.config.passwordRecoveryEnabled ? '<p class="auth-switch"><button class="link-button" data-action="auth-mode" data-value="forgot">Forgot password?</button></p>' : ''}<p class="auth-switch">${register ? 'Already part of Revature?' : 'New around here?'} <button class="link-button" data-action="auth-mode" data-value="${register ? 'login' : 'register'}">${register ? 'Sign in' : 'Create an account'}</button></p>${state.config.demoEnabled ? `<div class="auth-divider">TAKE A LOOK AROUND</div><div class="demo-actions"><button class="btn secondary" data-action="demo" data-value="CUSTOMER">${icon('user', true)} Customer demo</button><button class="btn secondary" data-action="demo" data-value="EMPLOYEE">${icon('users', true)} Employee demo</button></div><p class="auth-disclaimer">Explore with fictional accounts and funds. Demo activity is shared and persists between visits.</p>` : ''}<div class="auth-footer">© ${new Date().getFullYear()} Revature Banking · A more considered everyday.</div></div></section></main>`;
}
// Each menu entry holds [page identifier, icon name, visible text].
const customerNav = [
  ['overview', 'grid', 'Overview'],
  ['accounts', 'wallet', 'My accounts'],
  ['transfer', 'transfer', 'Transfer money'],
  ['activity', 'activity', 'Transactions'],
  ['profile', 'user', 'My profile'],
  ['tickets', 'note', 'Help tickets'],
];
const employeeNav = [
  ['directory', 'users', 'Customer directory'],
  ['review', 'wallet', 'Account review'],
  ['flags', 'flag', 'Open reviews'],
  ['notes', 'note', 'Search notes'],
  ['tickets', 'note', 'Help tickets'],
];
// Draw the shared layout: sidebar, header, and space for the selected page.
function shell() {
  document.title = isEmployee() ? 'Revature — Employee workspace' : 'Revature — Personal banking';
  // employee is true/false; user is the signed-in profile; nav selects the matching menu.
  const employee = isEmployee(),
    user = state.session.user,
    nav = employee ? employeeNav : customerNav;
  const title = nav.find((n) => n[0] === state.page)?.[2] || 'Overview';
  app.innerHTML = `<div class="shell"><button class="mobile-overlay" data-action="mobile-menu" aria-label="Close navigation"></button><aside class="sidebar">${brand()}<div class="nav-label">${employee ? 'EMPLOYEE WORKSPACE' : 'YOUR EVERYDAY'}</div><nav class="nav" aria-label="Main navigation">${nav.map(([page, symbol, text]) => `<a href="#${page}" class="nav-link ${state.page === page ? 'active' : ''}" ${state.page === page ? 'aria-current="page"' : ''}>${icon(symbol)}${text}</a>`).join('')}</nav><div class="sidebar-bottom"><div class="help-card">${icon(employee ? 'shield' : 'leaf')}<h3>${employee ? 'A little care goes a long way.' : 'A little clarity, every day.'}</h3><p>${employee ? 'Leave a clear note with every account review. The next person will thank you.' : 'Review your activity regularly and keep your contact details up to date.'}</p><a class="btn secondary full" href="#${employee ? 'flags' : 'profile'}">${employee ? 'View open reviews' : 'Manage your profile'} ${icon('arrow', true)}</a></div><div class="sidebar-footer"><div class="between"><div class="row"><span class="avatar">${esc(initials(user.name))}</span><div><div class="user-name">${esc(user.name)}</div><div class="user-role">${employee ? 'Bank employee' : 'Personal account'}</div></div></div><button class="icon-btn" data-action="logout" aria-label="Sign out" title="Sign out">${icon('logout', true)}</button></div></div>${state.config.demoEnabled ? '<div class="demo-label"><span class="demo-dot"></span> Demo environment · Fictional funds</div>' : ''}</div></aside><div class="main"><header class="topbar"><div class="row"><button class="mobile-toggle" data-action="mobile-menu" aria-label="Open navigation">${icon('menu')}</button><div class="breadcrumb">${icon(employee ? 'shield' : 'bank', true)} <span>${employee ? 'Workspace' : 'Personal banking'}</span>${icon('chevron', true)}<strong>${esc(title)}</strong></div></div><div class="topbar-tools">${!employee ? `<form class="header-search" data-form="global-search">${icon('search', true)}<input name="q" aria-label="Search transactions" placeholder="Search transactions…"><span class="key-hint">/</span></form>` : ''}<button class="icon-btn" data-action="session-info" aria-label="Session information" title="Session information">${icon('bell', true)}</button><span class="topbar-separator"></span><span class="avatar">${esc(initials(user.name))}</span></div></header><main id="content" class="content"><div class="loading" role="status"><span>Getting everything in place…</span></div></main></div></div>`;
}
function pageHeading(title, subtitle, action = '', eyebrow = '') {
  return `<div class="page-heading between"><div>${eyebrow ? `<div class="eyebrow">${esc(eyebrow)}</div>` : ''}<h1>${esc(title)}</h1><p class="muted">${esc(subtitle)}</p></div>${action}</div>`;
}
function footer() {
  return `<footer class="footer"><span>© ${new Date().getFullYear()} Revature Banking</span><span class="row">${icon('lock')} Your session is protected · All amounts in USD</span></footer>`;
}
function warningBanners() {
  return state.warnings.map((w) => notice(w)).join('');
}
// Load fresh account and transaction data from the server before drawing customer views.
async function loadCustomer() {
  state.accounts = await api('/accounts');
  // Ask for each account's history in parallel, then combine and sort the results below.
  const results = await Promise.all(
    state.accounts.map((a) => api(`/transactions?accountId=${a.id}`)),
  );
  state.transactions = results
    .flat()
    .sort((a, b) => new Date(b.createdAt) - new Date(a.createdAt) || a.id.localeCompare(b.id));
}
// A newer navigation makes an older response obsolete, so it must not redraw the page.
let navigationId = 0;
// Changing pages loads the data needed for that page, then redraws the screen.
async function navigate(page) {
  if (!state.session) return;
  const id = ++navigationId,
    allowed = (isEmployee() ? employeeNav : customerNav).map((n) => n[0]);
  state.page = allowed.includes(page) ? page : isEmployee() ? 'directory' : 'overview';
  state.pageNumber = 0;
  shell();
  try {
    if (state.page === 'tickets') {
      state.ticketThread = null;
      state.tickets = await api('/tickets');
    } else if (!isEmployee()) await loadCustomer();
    else if (state.page === 'flags') await loadFlags();
    else if (state.page === 'notes') {
      state.noteFilters = {};
      state.noteResults = await api('/notes');
    } else if (state.page === 'review' && state.reviewed) await loadReview();
    if (id !== navigationId || !state.session) return;
    renderPage();
  } catch (error) {
    if (id === navigationId && state.session)
      $('#content').innerHTML =
        `<div class="page-error">${icon('alert')}<h2>We couldn’t load this view.</h2><p>${esc(error.message)}</p><button class="btn secondary" data-action="refresh">Try again ${icon('arrow', true)}</button></div>`;
  }
}
// Choose which screen to draw from the current page and signed-in role.
// These screen choices help navigation; backend permission checks provide the actual protection.
function renderPage() {
  if (!state.session) return;
  let html;
  switch (state.page) {
    case 'accounts':
      html = accountsPage();
      break;
    case 'transfer':
      html = transferPage();
      break;
    case 'activity':
      html = activityPage();
      break;
    case 'tickets':
      html = ticketsPage();
      break;
    case 'profile':
      html = profilePage();
      break;
    case 'directory':
      html = directoryPage();
      break;
    case 'review':
      html = reviewPage();
      break;
    case 'flags':
      html = flagsPage();
      break;
    case 'notes':
      html =
        pageHeading(
          'Search internal notes',
          'Find related notes on one account or across all accounts.',
        ) +
        '<section class="panel">' +
        notesView(true) +
        '</section>';
      break;
    default:
      html = dashboard();
  }
  $('#content').innerHTML = warningBanners() + html + footer();
}
// 6. CUSTOMER SCREENS
// a is one account; review chooses whether its buttons lead to an employee review or customer view.
function accountTile(a, review = false) {
  return `<article class="account-tile ${a.type === 'SAVINGS' ? 'savings' : ''} ${a.status === 'CLOSED' ? 'closed' : ''}"><div class="between"><div class="row"><span class="account-type-icon">${icon(a.type === 'SAVINGS' ? 'leaf' : 'wallet')}</span><div><div class="account-title">${label(a.type)} account</div><div class="account-number">Account •• ${short(a.id)}</div></div></div><button class="icon-btn" data-action="${review ? 'review-account' : 'account-details'}" data-id="${a.id}" aria-label="View ${label(a.type)} account ${short(a.id)}">${icon('chevron', true)}</button></div><div class="account-balance mono">${money(a.balance)}</div><div class="between"><span class="badge ${a.status.toLowerCase()}">${label(a.status)}</span><button class="btn ghost small" data-action="${review ? 'review-account' : 'view-history'}" data-id="${a.id}">${review ? 'Review account' : 'View activity'} ${icon('arrow', true)}</button></div></article>`;
}
// Build the balance and money-in/out cards from the loaded accounts and current UTC month.
function stats() {
  const current = new Date(),
    month = state.transactions.filter((t) => {
      const d = new Date(t.createdAt);
      return (
        d.getUTCMonth() === current.getUTCMonth() && d.getUTCFullYear() === current.getUTCFullYear()
      );
    });
  const live = state.accounts.filter((a) => a.status !== 'CLOSED');
  const monthLabel = current.toLocaleDateString('en-US', { month: 'long', timeZone: 'UTC' });
  return `<div class="stats-grid"><div class="stat dark"><div class="stat-label">${icon('wallet', true)} Total balance</div><div class="stat-value mono">${money(sum(live.map((a) => a.balance)))}</div><div class="stat-detail">Across ${live.length} ${live.length === 1 ? 'open account' : 'open accounts'} ${icon('arrow', true)}</div></div><div class="stat"><span class="stat-icon">${icon('down', true)}</span><div class="stat-label">Money in</div><div class="stat-value mono">${money(sum(month.filter(isIn).map((t) => t.amount)))}</div><div class="stat-detail">${icon('calendar', true)} ${monthLabel} · Includes incoming transfers</div></div><div class="stat"><span class="stat-icon outgoing">${icon('up', true)}</span><div class="stat-label">Money out</div><div class="stat-value mono">${money(sum(month.filter((t) => !isIn(t)).map((t) => t.amount)))}</div><div class="stat-detail">${icon('calendar', true)} ${monthLabel} · Includes outgoing transfers</div></div></div>`;
}
// Draw recent resulting balances for one account. Number is used only for chart coordinates.
function chartPanel() {
  const account =
    state.accounts.find((a) => a.type === 'CHECKING' && a.status !== 'CLOSED') ||
    state.accounts.find((a) => a.status !== 'CLOSED');
  if (!account)
    return `<section class="panel"><div class="panel-header"><h2>Balance activity</h2>${icon('activity', true)}</div>${empty('A fresh start', 'Open an account to see your balance over time.', '', 'activity')}</section>`;
  const history = state.transactions
    .filter((t) => t.accountId === account.id)
    .slice(0, 8)
    .reverse();
  const values = history.map((t) => Number(t.resultingBalance)),
    max = Math.max(...values, 1),
    min = Math.min(...values, 0),
    range = max - min || 1;
  const points = values.map(
    (v, i) =>
      `${15 + (i * 225) / Math.max(values.length - 1, 1)},${103 - ((v - min) / range) * 80}`,
  );
  const graph =
    points.length > 1
      ? `<svg class="chart" viewBox="0 0 255 125" role="img" aria-label="${esc(label(account.type))} balance after its last ${history.length} transactions"><defs><linearGradient id="area" x1="0" x2="0" y1="0" y2="1"><stop stop-color="#a8c991" stop-opacity=".25"/><stop offset="1" stop-color="#a8c991" stop-opacity="0"/></linearGradient></defs><path d="M15 103H240M15 63H240M15 23H240" stroke="#eef2e8" fill="none" stroke-dasharray="3 5"/><polygon points="15,110 ${points.join(' ')} 240,110" fill="url(#area)"/><polyline points="${points.join(' ')}" fill="none" stroke="#89aa71" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"/><circle cx="${points.at(-1).split(',')[0]}" cy="${points.at(-1).split(',')[1]}" r="4" fill="#799e61" stroke="#fff" stroke-width="2"/></svg>`
      : `<div class="chart loading"><span>Activity appears after your first transactions.</span></div>`;
  return `<section class="panel"><div class="panel-header"><h2>Balance activity</h2>${icon('activity', true)}</div><div class="panel-body"><div class="chart-value mono">${money(account.balance)}</div><div class="chart-caption">${label(account.type)} •• ${short(account.id)} · Last ${history.length} transactions</div>${graph}<div class="chart-labels"><span>${history.length ? stamp(history[0].createdAt) : 'No transactions yet'}</span><span>Latest balance</span></div></div></section>`;
}
// Build the three money shortcuts. data-action/value connect each button to clickAction.
function quickActions() {
  return `<section class="panel"><div class="panel-header"><h2>Move money</h2><span class="muted">${icon('transfer', true)}</span></div><div class="quick-actions"><button class="quick-action" data-action="money" data-value="deposit"><span>${icon('plus')}</span>Add money</button><button class="quick-action" data-action="go" data-value="transfer"><span>${icon('transfer')}</span>Transfer</button><button class="quick-action" data-action="money" data-value="withdraw"><span>${icon('up')}</span>Withdraw</button></div><a class="mini-transfer" href="#transfer">${icon('bank')}<div><strong>Between accounts or to someone new</strong><p>One simple, secure transfer.</p></div>${icon('chevron', true)}</a></section>`;
}
// Combine the heading, summary cards, account cards, recent history, and right-hand panels.
// dashboard-grid/dashboard-right group the columns; CSS controls their placement.
function dashboard() {
  const name = state.session.user.name.split(' ')[0],
    hour = new Date().getHours();
  return (
    pageHeading(
      `Good ${hour < 12 ? 'morning' : hour < 17 ? 'afternoon' : 'evening'}, ${name}.`,
      'Here’s where things stand. Let’s make today a little clearer.',
      `<button class="btn primary" data-action="open-account">${icon('plus', true)} Open account</button>`,
      new Date().toLocaleDateString('en-US', {
        weekday: 'long',
        month: 'long',
        day: 'numeric',
        year: 'numeric',
      }),
    ) +
    stats() +
    `<div class="dashboard-grid"><div><section class="panel"><div class="panel-header"><div><h2>Your accounts</h2><p>A place for the everyday. And everything ahead.</p></div><a href="#accounts" class="btn ghost small">View all ${icon('arrow', true)}</a></div><div class="panel-body"><div class="account-grid">${
      state.accounts
        .filter((a) => a.status !== 'CLOSED')
        .slice(0, 2)
        .map((a) => accountTile(a))
        .join('') ||
      `<button class="open-account-callout" data-action="open-account">${icon('plus')}Open your first account</button>`
    }</div></div><div class="panel-footer"><span class="muted">${icon('shield', true)} Your banking, in one place.</span><a href="#accounts" class="btn ghost">Manage accounts ${icon('arrow', true)}</a></div></section><section class="panel activity-panel"><div class="panel-header"><div><h2>Recent transactions</h2><p>The little details. All accounted for.</p></div><a href="#activity" class="btn ghost small">View all ${icon('arrow', true)}</a></div>${transactionTable(state.transactions.slice(0, 5))}</section></div><aside class="dashboard-right stack">${quickActions()}${chartPanel()}<div class="insight-card">${icon('leaf')}<h3>Good things start with a little clarity.</h3><p>Give every dollar a place. Move money between your checking and savings whenever you need.</p></div></aside></div>`
  );
}
// Pick the readable label for a transaction, including which account it came from or went to.
function txTitle(t) {
  if (t.type === 'DEPOSIT') return 'Money added';
  if (t.type === 'WITHDRAWAL') return 'Cash withdrawal';
  return `${t.type.startsWith('WIRE') ? 'Wire transfer' : 'Account transfer'} ${isIn(t) ? 'received' : 'sent'}`;
}
// Reuse the same transaction table on the dashboard and the full history page.
function transactionTable(transactions, full = false) {
  if (!transactions.length)
    return empty(
      'Nothing here just yet',
      'Your transactions will appear here as you add, withdraw, or move money.',
      '',
      'activity',
    );
  return `<div class="table-wrap"><table><thead><tr><th>Transaction</th><th>Date</th><th class="hide-mobile">Account</th>${full ? '<th class="hide-mobile">Resulting balance</th>' : ''}<th class="text-right">Amount</th><th class="hide-mobile">Status</th></tr></thead><tbody>${transactions.map((t) => `<tr><td><div class="row"><span class="transaction-icon ${isIn(t) ? '' : 'out'}">${icon(t.type.includes('TRANSFER') || t.type.includes('WIRE') ? 'transfer' : isIn(t) ? 'down' : 'up', true)}</span><div><div class="transaction-name">${txTitle(t)}</div><div class="transaction-sub">${t.counterpartyAccountId ? `${isIn(t) ? 'From' : 'To'} account •• ${short(t.counterpartyAccountId)}` : 'Personal banking'}${full ? ` · ${esc(t.id.slice(0, 8))}` : ''}</div></div></div></td><td>${stamp(t.createdAt)}<div class="transaction-sub">${new Date(t.createdAt).toLocaleTimeString('en-US', { hour: '2-digit', minute: '2-digit' })}</div></td><td class="hide-mobile">•• ${short(t.accountId)}</td>${full ? `<td class="hide-mobile mono">${money(t.resultingBalance)}</td>` : ''}<td class="text-right amount mono ${isIn(t) ? 'in' : ''}">${isIn(t) ? '+' : '−'}${money(t.amount)}</td><td class="hide-mobile"><span class="status-posted">Completed</span></td></tr>`).join('')}</tbody></table></div>`;
}
// Show all customer accounts and their status, with an option to open another account.
function accountsPage() {
  return (
    pageHeading(
      'A place for every possibility.',
      'Manage your everyday spending and your plans for tomorrow.',
      `<button class="btn primary" data-action="open-account">${icon('plus', true)} Open account</button>`,
      'YOUR ACCOUNTS',
    ) +
    state.accounts
      .filter((a) => a.status === 'FROZEN')
      .map((a) =>
        notice(
          `${label(a.type)} account •• ${short(a.id)} is frozen. Money movement is paused; please contact your bank to review the account.`,
        ),
      )
      .join('') +
    `<div class="panel"><div class="panel-header"><h2>All accounts</h2><span class="badge">${state.accounts.length} total</span></div><div class="panel-body"><div class="account-grid">${state.accounts.map((a) => accountTile(a)).join('')}<button class="open-account-callout" data-action="open-account">${icon('plus')}Make room for a new account<span class="muted">Checking or savings. Your choice.</span></button></div></div></div>`
  );
}
// Build the source/destination selectors and amount input; this screen does not move money.
function transferPage() {
  const accounts = activeAccounts();
  if (!accounts.length)
    return (
      pageHeading('A little movement. A lot of possibility.', 'Move money where you need it.') +
      `<div class="panel">${empty('Let’s start with an account', 'Open an active account before making a transfer.', '<button class="btn primary" data-action="open-account">Open account</button>', 'transfer')}</div>`
    );
  const own = state.destination === 'own';
  return (
    pageHeading(
      'Put your money in motion.',
      'Between your accounts or to another customer. Simple, either way.',
      '',
      'MOVE MONEY',
    ) +
    `<div class="transfer-layout"><section class="panel"><div class="transfer-form"><form data-form="transfer-preview"><div class="form-section"><span class="step">1</span> Choose where it goes</div><div class="segment"><button type="button" data-action="destination" data-value="own" class="${own ? 'selected' : ''}">My accounts</button><button type="button" data-action="destination" data-value="other" class="${!own ? 'selected' : ''}">Another customer</button></div>${accountSelect(accounts, 'sourceId', 'From account')}${own ? `<div class="field"><label for="destinationId">To account</label><select id="destinationId" name="destinationId" required>${options(accounts, accounts[1]?.id, accounts[0]?.id)}</select>${accounts.length < 2 ? '<small>Open a second active account to move money between your accounts.</small>' : ''}</div>` : field('destinationId', 'Recipient account ID', 'text', 'Enter the recipient’s account ID', 'required inputmode="numeric" pattern="[0-9]+"')}<div class="divider"></div><div class="form-section"><span class="step">2</span> Set the amount</div>${amountField()}<div class="form-error" role="alert"></div><div class="form-actions"><button class="btn primary" type="submit" ${own && accounts.length < 2 ? 'disabled' : ''}>Review transfer ${icon('arrow', true)}</button></div></form><div class="security-note">${icon('lock')} You’ll review the details before any money moves. Transfers are completed together or not at all.</div></div></section><aside class="stack"><section class="panel"><div class="panel-header"><h2>Good to know</h2>${icon('shield', true)}</div><div class="panel-body"><dl class="summary-list"><div><dt>Transfer fee</dt><dd>$0.00</dd></div><div><dt>Currency</dt><dd>US dollars</dd></div><div><dt>Availability</dt><dd>Immediate on completion</dd></div></dl><p class="muted"><small>Make sure the recipient account ID is correct. You can find your transfer in Transactions once it’s complete.</small></p></div></section><div class="insight-card">${icon('transfer')}<h3>A little here. A little there.</h3><p>Build a saving habit by moving a little money to savings whenever it works for you.</p></div></aside></div>`
  );
}
// Apply the customer's search, account, transaction-type, and UTC date filters to loaded history.
function filteredTransactions() {
  const f = state.filters,
    text = state.search.toLowerCase();
  return state.transactions.filter(
    (t) =>
      (!f.accountId || t.accountId === f.accountId) &&
      (!f.type || t.type === f.type) &&
      (!f.from || t.createdAt >= `${f.from}T00:00:00Z`) &&
      (!f.to || new Date(t.createdAt) <= new Date(`${f.to}T23:59:59.999Z`)) &&
      (!text ||
        `${txTitle(t)} ${t.id} ${t.accountId} ${t.counterpartyAccountId || ''} ${t.amount}`
          .toLowerCase()
          .includes(text)),
  );
}
const transactionTypes = [
  'DEPOSIT',
  'WITHDRAWAL',
  'TRANSFER_IN',
  'TRANSFER_OUT',
  'WIRE_IN',
  'WIRE_OUT',
];
// Show the filtered history table, CSV export, and Previous/Next controls.
function activityPage() {
  const rows = filteredTransactions(),
    f = state.filters;
  return (
    pageHeading(
      'Every little detail.',
      'A clear record of where your money has been.',
      `<button class="btn secondary" data-action="export">${icon('download', true)} Export CSV</button>`,
      'YOUR TRANSACTIONS',
    ) +
    `<section class="panel"><div class="panel-header"><h2>Transaction history</h2><span class="muted"><small>${rows.length} ${rows.length === 1 ? 'transaction' : 'transactions'}</small></span></div><form class="table-tools" data-form="history-filters"><label class="sr-only" for="filter-account">Filter account</label><select id="filter-account" name="accountId"><option value="">All accounts</option>${state.accounts.map((a) => `<option value="${a.id}" ${f.accountId === a.id ? 'selected' : ''}>${label(a.type)} •• ${short(a.id)}</option>`).join('')}</select><label class="sr-only" for="filter-type">Transaction type</label><select id="filter-type" name="type"><option value="">All types</option>${transactionTypes.map((t) => `<option ${f.type === t ? 'selected' : ''}>${t}</option>`).join('')}</select><label class="sr-only" for="filter-from">From date, UTC</label><input id="filter-from" name="from" type="date" value="${esc(f.from)}" aria-label="From date, UTC"><label class="sr-only" for="filter-to">To date, UTC</label><input id="filter-to" name="to" type="date" value="${esc(f.to)}" aria-label="To date, UTC"><button class="btn primary small">Apply filters</button><button class="btn ghost small" type="button" data-action="reset-filters">Reset</button></form>${state.search ? `<div class="table-tools"><span class="badge">Search: ${esc(state.search)} <button class="link-button" data-action="clear-search" aria-label="Clear search">×</button></span></div>` : ''}${transactionTable(rows.slice(state.pageNumber * 12, (state.pageNumber + 1) * 12), true)}<div class="panel-footer"><span class="muted">${rows.length ? `${state.pageNumber * 12 + 1}–${Math.min((state.pageNumber + 1) * 12, rows.length)} of ${rows.length}` : 'No matching transactions'} · Dates filtered in UTC</span><div class="row"><button class="btn ghost small" data-action="page-back" ${state.pageNumber === 0 ? 'disabled' : ''}>Previous</button><button class="btn ghost small" data-action="page-next" ${(state.pageNumber + 1) * 12 >= rows.length ? 'disabled' : ''}>Next</button></div></div></section>`
  );
}
// Show the customer's details and the name/email update form.
function ticketMessageField(label) {
  return `<div class="field"><label for="ticket-message">${label}</label>
    <textarea id="ticket-message" name="message" rows="4" maxlength="4000" required></textarea></div>`;
}

function ticketsPage() {
  const employee = isEmployee();
  if (state.ticketThread) {
    const { ticket, message, replies } = state.ticketThread;
    const open = ticket.status === 'OPEN';
    return pageHeading(ticket.subject, `Ticket #${ticket.id} · ${label(ticket.status)}`,
      '<button class="btn secondary" data-action="ticket-list">All tickets</button>') +
      `<section class="panel ticket-thread">
        <article><h2>${employee ? `Customer #${esc(ticket.customerId)}` : 'Your message'}</h2>
          <small class="muted">${stamp(ticket.createdAt)}</small><p>${esc(message)}</p></article>
        ${replies.map(reply => `<article><h3>${employee ? `Employee #${esc(reply.employeeId)}` : 'Support reply'}</h3>
          <small class="muted">${stamp(reply.createdAt)}</small><p>${esc(reply.message)}</p></article>`).join('')}
        ${employee && open ? `<form data-form="ticket-reply">
          ${ticketMessageField('Reply')}<div class="form-error" role="alert"></div>
          <button class="btn primary">Send reply</button></form>` : ''}
        ${employee ? `<button class="btn secondary" data-action="ticket-status"
          data-value="${open ? 'CLOSED' : 'OPEN'}">${open ? 'Close ticket' : 'Reopen ticket'}</button>` : ''}
      </section>`;
  }

  return pageHeading('Help tickets', employee ? 'Review and reply to customer tickets.' : 'Ask for help and read replies.') +
    `<section class="panel ticket-thread">
      ${state.tickets.length ? state.tickets.map(ticket => `<div class="between">
        <div><h3>${esc(ticket.subject)}</h3>
          <small class="muted">#${esc(ticket.id)} · ${label(ticket.status)} · ${stamp(ticket.createdAt)}
            ${employee ? ` · Customer #${esc(ticket.customerId)}` : ''}</small></div>
        <button class="btn secondary" data-action="view-ticket" data-id="${esc(ticket.id)}">View ticket</button>
      </div>`).join('') : '<p class="muted">No help tickets yet.</p>'}
    </section>` +
    (employee ? '' : `<section class="panel">
      <div class="panel-header"><h2>Create a help ticket</h2></div>
      <form class="profile-form" data-form="create-ticket">
        ${field('subject', 'Subject', 'text', '', 'required maxlength="120"')}
        ${ticketMessageField('Message')}
        <div class="form-error" role="alert"></div>
        <div class="form-actions"><button class="btn primary">Submit ticket</button></div>
      </form>
    </section>`);
}

async function openTicket(ticketId) {
  const id = navigationId;
  const thread = await api('/ticket?' + query({ ticketId }));
  if (!state.session || id !== navigationId) return;
  state.ticketThread = thread;
  renderPage();
}

function profilePage() {
  const user = state.session.user;
  return (
    pageHeading(
      'The details that make you, you.',
      'Keep your information current so we can stay in touch.',
      '',
      'MY PROFILE',
    ) +
    `<div class="profile-layout"><section class="panel profile-card"><span class="avatar">${esc(initials(user.name))}</span><h2>${esc(user.name)}</h2><p class="muted">@${esc(user.username)}</p><span class="badge">Personal banking</span><div class="divider"></div><p class="muted">Customer ID · ${esc(user.id)}</p></section><section class="panel"><div class="panel-header"><div><h2>Personal information</h2><p>Your profile. Always up to date.</p></div>${icon('user', true)}</div><form class="profile-form" data-form="profile">${field('name', 'Full name', 'text', '', `required maxlength="100" autocomplete="name" value="${esc(user.name)}"`)}${field('email', 'Email address', 'email', '', `required maxlength="254" autocomplete="email" value="${esc(user.email)}"`)}<div class="notice info">${icon('lock')}<span>Your username is fixed to protect your sign-in identity. Updating your name or email won’t change your accounts.</span></div><div class="form-error" role="alert"></div><div class="form-actions"><button class="btn primary">Save changes ${icon('check', true)}</button></div></form></section></div>` +
    (user.username.startsWith('demo.') ? '' : `<section class="panel">
      <div class="panel-header"><h2>Change password</h2></div>
      <form class="profile-form" data-form="change-password">
        ${field('currentPassword', 'Current password', 'password', '', 'required maxlength="128" autocomplete="current-password"')}
        ${passwordFields()}
        <div class="form-error" role="alert"></div>
        <div class="form-actions"><button class="btn primary">Change password</button></div>
      </form>
    </section>`)
  );
}
// 7. EMPLOYEE SCREENS
// Search customers, then reuse account cards to open a staff review.
function directoryPage() {
  return (
    pageHeading(
      'A little care. A better banking day.',
      'Find a customer, understand their needs, and help them move forward.',
      '',
      'EMPLOYEE WORKSPACE',
    ) +
    `<section class="panel"><div class="panel-header"><div><h2>Customer directory</h2><p>Search by name, username, or email address.</p></div>${icon('users', true)}</div><div class="panel-body"><form class="search-box" data-form="customer-search"><label class="sr-only" for="customer-search">Search customers</label><input id="customer-search" name="q" placeholder="Search for a customer…" value="${esc(state.customerQuery || '')}" required maxlength="100"><button class="btn primary">${icon('search', true)} Search</button></form><div class="customer-grid">${state.customers.map((c) => `<article class="panel customer-card"><div class="between"><span class="avatar">${esc(initials(c.name))}</span><span class="badge">ID ${c.id}</span></div><h3>${esc(c.name)}</h3><p>@${esc(c.username)}</p><p>${esc(c.email)}</p><button class="btn secondary full" data-action="customer-accounts" data-id="${c.id}">View accounts ${icon('arrow', true)}</button></article>`).join('')}</div>${!state.customers.length ? empty(state.customerQuery ? 'No customers found' : 'A name is a good place to start.', state.customerQuery ? 'Try another name, username, or email address.' : 'Search above to view a customer’s accounts and help with their banking.', '', 'search') : ''}</div></section>${state.selectedCustomer ? `<section class="panel activity-panel"><div class="panel-header"><div><h2>${esc(state.selectedCustomer.name)}’s accounts</h2><p>Customer ID ${state.selectedCustomer.id} · ${esc(state.selectedCustomer.email)}</p></div><span class="badge">${state.customerAccounts.length} accounts</span></div><div class="panel-body"><div class="account-grid">${state.customerAccounts.map((a) => accountTile(a, true)).join('')}</div>${!state.customerAccounts.length ? empty('No accounts yet', 'This customer hasn’t opened a bank account.') : ''}</div></section>` : ''}`
  );
}
// Load the employee account-review data from the backend.
async function loadReview() {
  state.reviewed = await api(`/account?accountId=${state.reviewed.id}`);
  const id = state.reviewed.id;
  if (state.reviewTab === 'transactions')
    state.reviewData = await api(`/transactions?accountId=${id}`);
  if (state.reviewTab === 'notes') {
    state.noteFilters = {};
    state.allNotes = await api(`/notes?accountId=${id}`);
    state.reviewData = state.allNotes;
  }
  if (state.reviewTab === 'logs') state.reviewData = await api(`/logs?accountId=${id}`);
  if (state.reviewTab === 'drafts') state.reviewData = await api(`/drafts?accountId=${id}`);
}
// Build account controls and tabs for history, published notes, private drafts, and activity logs.
function reviewPage() {
  const a = state.reviewed;
  return (
    pageHeading(
      'The full picture. In one place.',
      'Review accounts, help with a transfer, and leave a clear record.',
      '',
      'ACCOUNT REVIEW',
    ) +
    `<form class="search-box" data-form="review-search"><label class="sr-only" for="review-id">Account ID</label><input id="review-id" name="accountId" placeholder="Enter an account ID to review…" inputmode="numeric" pattern="[0-9]+" value="${a ? a.id : ''}" required><button class="btn primary">Review account ${icon('arrow', true)}</button></form>${
      !a
        ? `<section class="panel">${empty('Start with an account.', 'Enter an account ID above, or find a customer in the directory.', '<a class="btn secondary" href="#directory">Search customers</a>', 'wallet')}</section>`
        : `<section class="panel"><div class="review-banner"><div><div class="row"><span class="account-type-icon">${icon(a.type === 'SAVINGS' ? 'leaf' : 'wallet')}</span><div><h2>${label(a.type)} account •• ${short(a.id)}</h2><small class="muted">Customer ID ${a.customerId}</small></div><span class="badge ${a.status.toLowerCase()}">${label(a.status)}</span></div><div class="stat-value mono">${money(a.balance)}</div><small class="muted">Current account balance</small></div><div class="review-actions"><button class="btn secondary" data-action="wire" ${a.status !== 'ACTIVE' ? 'disabled' : ''}>${icon('transfer', true)} Wire transfer</button><button class="btn ${a.status === 'FROZEN' ? 'primary' : 'secondary'}" data-action="status" ${a.status === 'CLOSED' ? 'disabled' : ''}>${icon('shield', true)} ${a.status === 'FROZEN' ? 'Unfreeze' : 'Freeze'}</button><button class="btn secondary" data-action="add-note">${icon('plus', true)} Add note</button></div></div><div class="tabs" role="tablist" aria-label="Account review sections">${[
            ['transactions', 'Transactions'],
            ['notes', 'Account notes'],
            ['logs', 'Activity log'],
            ['drafts', 'My drafts'],
          ]
            .map(
              ([id, title]) =>
                `<button role="tab" aria-selected="${state.reviewTab === id}" data-action="review-tab" data-value="${id}" class="${state.reviewTab === id ? 'active' : ''}">${title}</button>`,
            )
            .join(
              '',
            )}</div>${state.reviewTab === 'transactions' ? transactionTable(state.reviewData, true) : state.reviewTab === 'notes' ? notesView() : state.reviewTab === 'drafts' ? draftsView() : logsView()}</section>`
    }`
  );
}
// The same filter controls work on an account review and on the cross-account search page.
// global chooses cross-account search results; otherwise use the selected account's notes.
function notesView(global = false) {
  const f = state.noteFilters || {},
    rows = global ? state.noteResults : state.reviewData;
  const resolved = new Set(
    (global ? rows : state.allNotes)
      .filter((n) => n.resolvesNoteId && n.tags.includes('resolved'))
      .map((n) => n.resolvesNoteId),
  );
  return `<form class="table-tools" data-form="note-filters" data-global="${global}">
    ${global ? `<label class="sr-only" for="note-account">Account ID</label><input id="note-account" name="accountId" placeholder="Account ID (all if blank)" inputmode="numeric" pattern="[0-9]+" value="${esc(f.accountId || '')}">` : ''}
    <label class="sr-only" for="note-tags">Filter tags</label><input id="note-tags" name="tags" placeholder="Tags, comma-separated" value="${esc(f.tags || '')}">
    <label class="sr-only" for="note-match">Tag matching</label><select id="note-match" name="match"><option value="ANY" ${f.match !== 'ALL' ? 'selected' : ''}>Any tag</option><option value="ALL" ${f.match === 'ALL' ? 'selected' : ''}>All tags</option></select>
    <label class="sr-only" for="note-author">Author ID</label><input id="note-author" name="author" placeholder="Author employee ID" inputmode="numeric" pattern="[0-9]+" value="${esc(f.author || '')}">
    <label class="sr-only" for="note-from">From date, UTC</label><input id="note-from" type="date" name="from" value="${esc(f.from || '')}">
    <label class="sr-only" for="note-to">To date, UTC</label><input id="note-to" type="date" name="to" value="${esc(f.to || '')}">
    <button class="btn primary small">Filter notes</button><button class="btn ghost small" type="button" data-action="reset-note-filters">Reset</button>
  </form><div class="notes-grid">${
    rows
      .map(
        (n) => `<article class="note-card">
    <div class="between"><span class="badge">Account #${esc(n.accountId)}</span><small class="muted">${stamp(n.createdAt)}</small></div>
    <p>${esc(n.text)}</p><div>${n.tags.map((t) => `<span class="tag">${esc(t)}</span>`).join('')}</div>
    <div class="note-meta"><span>By employee #${esc(n.employeeId)}</span><span>Note ${esc(n.id.slice(0, 8))}</span>${n.transactionId ? `<span>Transaction ${esc(n.transactionId.slice(0, 8))}</span>` : ''}${n.resolvesNoteId ? `<span>Resolves ${esc(n.resolvesNoteId.slice(0, 8))}</span>` : ''}</div>
    ${n.tags.includes('suspicious-activity') && !global ? `<div class="form-actions">${resolved.has(n.id) ? '<span class="badge">Review resolved</span>' : `<button class="btn secondary small" data-action="resolve-flag" data-id="${n.id}">Resolve review ${icon('check', true)}</button>`}</div>` : ''}
    </article>`,
      )
      .join('') ||
    empty('No matching notes', 'Try different tags, an author, or a date range.', '', 'note')
  }</div>`;
}
// Display the employee audit records and their employee/action/date filters.
function logsView() {
  return `<form class="table-tools" data-form="log-filters"><label class="sr-only" for="log-employee">Employee ID</label><input id="log-employee" name="employee" placeholder="Employee ID" inputmode="numeric" pattern="[0-9]+"><label class="sr-only" for="log-action">Action type</label><select id="log-action" name="action"><option value="">All actions</option>${['VIEW_ACCOUNT', 'VIEW_HISTORY', 'WIRE_TRANSFER', 'FREEZE', 'UNFREEZE', 'CREATE_NOTE', 'VIEW_NOTES', 'VIEW_LOGS', 'RESOLVE_FLAG', 'CREATE_DRAFT', 'UPDATE_DRAFT', 'DELETE_DRAFT'].map((a) => `<option>${a}</option>`).join('')}</select><label class="sr-only" for="log-from">From date, UTC</label><input id="log-from" type="date" name="from"><label class="sr-only" for="log-to">To date, UTC</label><input id="log-to" type="date" name="to"><button class="btn primary small">Filter log</button><button class="btn ghost small" type="button" data-action="review-tab" data-value="logs">Reset</button></form>${!state.reviewData.length ? empty('No matching activity', 'Employee account actions are recorded here automatically.', '', 'activity') : `<div class="table-wrap"><table><thead><tr><th>Action</th><th>Employee</th><th>Details</th><th>Date</th></tr></thead><tbody>${state.reviewData.map((l) => `<tr><td><span class="badge">${label(l.action)}</span></td><td>#${l.employeeId}</td><td title="${esc(l.details)}">${esc(l.details)}</td><td>${stamp(l.createdAt)}<div class="transaction-sub">${new Date(l.createdAt).toLocaleTimeString()}</div></td></tr>`).join('')}</tbody></table></div>`}`;
}
// Load the IDs of accounts needing review, then fetch the account cards for those IDs.
async function loadFlags() {
  const ids = await api('/flags');
  state.flags = await Promise.all(ids.map((id) => api(`/account?accountId=${id}`)));
}
// Show accounts with at least one unresolved suspicious-activity note.
function flagsPage() {
  return (
    pageHeading(
      'Give the right things your attention.',
      'Accounts with unresolved suspicious-activity notes, ready for review.',
      `<button class="btn secondary" data-action="refresh">${icon('activity', true)} Refresh</button>`,
      'OPEN REVIEWS',
    ) +
    `<section class="panel"><div class="panel-header"><h2>Accounts needing a closer look</h2><span class="badge frozen">${state.flags.length} open</span></div><div class="panel-body"><div class="account-grid">${state.flags.map((a) => accountTile(a, true)).join('')}</div>${!state.flags.length ? empty('A little peace of mind.', 'There are no accounts with unresolved suspicious-activity flags.', '', 'shield') : ''}</div></section>`
  );
}
// 8. ENTRY FORMS AND REVIEW DIALOGS
// kind is deposit or withdraw. Reuse one form and change its labels for the chosen operation.
function moneyModal(kind) {
  if (!activeAccounts().length) {
    toast('Open an active account before moving money.', true);
    return;
  }
  const deposit = kind === 'deposit';
  openModal(
    modalTop(
      deposit ? 'A little more possibility.' : 'Make a withdrawal.',
      deposit ? 'Add funds to your account.' : 'Choose an account and amount.',
      deposit ? 'plus' : 'up',
    ) +
      `<form data-form="money-preview" data-kind="${kind}">${accountSelect()}${amountField()}${deposit ? notice('This app records a deposit; it does not charge a card or connect to an external bank.', true) : ''}<div class="form-error" role="alert"></div><div class="form-actions"><button type="button" class="btn secondary" data-action="close-modal">Cancel</button><button class="btn primary">Review ${deposit ? 'deposit' : 'withdrawal'} ${icon('arrow', true)}</button></div></form>`,
  );
}
// let allows the pending operation to be replaced for review and cleared after success.
let pendingOperation = null;
// This step only prepares a review screen. Money moves after the user confirms.
// kind is the operation name; payload contains the account IDs, amount, and any reason.
function confirmMoney(kind, payload) {
  const source = [
    ...state.accounts,
    ...state.customerAccounts,
    ...(state.reviewed ? [state.reviewed] : []),
  ].find((a) => a.id === (payload.sourceId || payload.accountId));
  pendingOperation = { kind, payload, key: requestId() };
  const name =
    kind === 'wire'
      ? 'wire transfer'
      : kind === 'transfer'
        ? 'transfer'
        : kind === 'deposit'
          ? 'deposit'
          : 'withdrawal';
  openModal(
    modalTop(
      `Review your ${name}.`,
      'A moment to make sure everything looks right.',
      kind === 'deposit' ? 'down' : 'transfer',
    ) +
      `<div class="confirmation-label">${label(name)} amount</div><div class="confirmation-amount mono">${money(payload.amount)}</div><dl class="summary-list"><div><dt>${kind === 'deposit' ? 'To account' : 'From account'}</dt><dd>${source ? `${label(source.type)} ` : ''}•• ${short(payload.sourceId || payload.accountId)}</dd></div>${payload.destinationId ? `<div><dt>To account</dt><dd>•• ${short(payload.destinationId)}</dd></div>` : ''}<div><dt>Currency</dt><dd>USD</dd></div><div><dt>Fee</dt><dd>$0.00</dd></div>${payload.reason ? `<div><dt>Reason</dt><dd>${esc(payload.reason)}</dd></div>` : ''}</dl>${notice('Check the account details carefully. A completed transaction cannot be undone from this screen.', true)}<form data-form="confirm-money"><div class="form-error" role="alert"></div><div class="form-actions"><button type="button" class="btn secondary" data-action="close-modal">Cancel</button><button class="btn primary">Confirm ${name} ${icon('arrow', true)}</button></div></form>`,
  );
}
// Ask for the new account type. Submission goes through submitForm like other forms.
function openAccountModal() {
  openModal(
    modalTop('Room for what’s next.', 'Choose an account that fits your plans.', 'wallet') +
      `<form data-form="open-account"><div class="field"><label for="type">Account type</label><select id="type" name="type"><option value="CHECKING">Checking — for your everyday</option><option value="SAVINGS">Savings — for what’s ahead</option></select><small>New accounts open with a $0.00 balance. You can add money once it’s open.</small></div><div class="form-error" role="alert"></div><div class="form-actions"><button type="button" class="btn secondary" data-action="close-modal">Not now</button><button class="btn primary">Open account ${icon('plus', true)}</button></div></form>`,
  );
}
// Find the selected customer account and show its status, balance, history, and closure option.
function accountDetails(id) {
  const a = state.accounts.find((a) => a.id === id);
  if (!a) return;
  openModal(
    modalTop(
      `${label(a.type)} account`,
      `Your everyday, a little more organized.`,
      a.type === 'SAVINGS' ? 'leaf' : 'wallet',
    ) +
      `<div class="confirmation-amount mono">${money(a.balance)}</div><div class="confirmation-label">Current balance</div><dl class="summary-list"><div><dt>Account ID</dt><dd>${a.id}</dd></div><div><dt>Status</dt><dd><span class="badge ${a.status.toLowerCase()}">${label(a.status)}</span></dd></div><div><dt>Account holder</dt><dd>${esc(state.session.user.name)}</dd></div><div><dt>Currency</dt><dd>USD</dd></div></dl>${a.status === 'FROZEN' ? notice('This account is frozen. Please contact the bank to complete a review before moving money.') : ''}<div class="form-actions"><button class="btn secondary" data-action="view-history" data-id="${a.id}">View activity</button>${a.status !== 'CLOSED' ? `<button class="btn danger" data-action="close-account" data-id="${a.id}" ${a.status !== 'ACTIVE' || Number(a.balance) !== 0 ? 'disabled title="Only an active account with a zero balance can be closed"' : ''}>Close account</button>` : ''}</div>${a.status !== 'CLOSED' && Number(a.balance) !== 0 ? '<p class="security-note">Move or withdraw the full balance before closing this account.</p>' : ''}`,
  );
}
// Collect destination, amount, and the required employee explanation for a wire.
function wireModal() {
  const a = state.reviewed;
  openModal(
    modalTop(
      'Help money find its way.',
      `Initiate a wire from account •• ${short(a.id)}.`,
      'transfer',
    ) +
      `<form data-form="wire-preview">${field('destinationId', 'Recipient account ID', 'text', 'Destination account ID', 'required inputmode="numeric" pattern="[0-9]+"')}${amountField()}<div class="field"><label for="reason">Reason and requesting customer</label><textarea id="reason" name="reason" placeholder="Explain the wire and who requested it…" required maxlength="4000"></textarea><small>This reason becomes an internal account note.</small></div><div class="form-error" role="alert"></div><div class="form-actions"><button type="button" class="btn secondary" data-action="close-modal">Cancel</button><button class="btn primary">Review wire ${icon('arrow', true)}</button></div></form>`,
  );
}
// Collect a required reason before freezing an account or completing an unfreeze review.
function statusModal() {
  const frozen = state.reviewed.status === 'FROZEN';
  openModal(
    modalTop(
      frozen ? 'Ready for a fresh start?' : 'Pause and take a closer look.',
      frozen
        ? 'Unfreeze this account after completing your review.'
        : 'Freeze this account to pause money movement.',
      'shield',
    ) +
      `<form data-form="status"><div class="field"><label for="reason">${frozen ? 'Review outcome' : 'Freeze reason'}</label><textarea id="reason" name="reason" placeholder="Leave a clear explanation for the next employee…" required maxlength="4000"></textarea><small>Your explanation is saved as an account note.</small></div><div class="form-error" role="alert"></div><div class="form-actions"><button type="button" class="btn secondary" data-action="close-modal">Cancel</button><button class="btn primary">${frozen ? 'Unfreeze' : 'Freeze'} account</button></div></form>`,
  );
}
// Load suggested tags before opening the form. Java normalizes and validates saved tags.
async function noteModal(draft = null) {
  const n = draft?.note;
  state.suggestedTags = await api('/tags');
  openModal(
    modalTop(
      draft ? 'Edit private draft' : 'Add an account note',
      'Choose one or more tags. Published notes are permanent.',
      'note',
    ) +
      `<form data-form="${draft ? 'edit-draft' : 'add-note'}" ${draft ? `data-id="${n.id}" data-revision="${draft.revision}"` : ''}>
    <div class="field"><label for="text">Note</label><textarea id="text" name="text" required maxlength="4000" placeholder="What should the next employee know?">${esc(n?.text || '')}</textarea></div>
    ${field('transactionId', 'Related transaction UUID <span>· Optional</span>', 'text', 'Paste the complete transaction UUID', `value="${esc(n?.transactionId || '')}"`)}
    ${field('tags', 'Tags · Required', 'text', 'wire-transfer, customer-request', `required maxlength="800" value="${esc(n?.tags?.join(', ') || '')}"`)}
    <small>Use comma-separated tags. Spaces become hyphens; case and duplicates are normalized. New tags are welcome.</small>
    <p class="muted">Suggested / existing tags</p><div class="form-actions">${state.suggestedTags.map((t) => `<button type="button" class="btn ghost small" data-action="suggest-tag" data-value="${esc(t)}">${esc(t)}</button>`).join('')}</div>
    <p class="security-note">${icon('lock')} Drafts are private and editable. Add a new note to correct published information.</p>
    <div class="form-error" role="alert"></div><div class="form-actions"><button type="button" class="btn secondary" data-action="close-modal">Cancel</button>
    ${!draft ? '<button type="submit" name="intent" value="draft" class="btn secondary">Save private draft</button>' : ''}<button type="submit" name="intent" value="publish" class="btn primary">${draft ? 'Save draft changes' : 'Save note'} ${icon('check', true)}</button></div></form>`,
  );
}
// Show only this employee's private drafts, including their version number and edit/publish controls.
function draftsView() {
  return `<div class="panel-body">${notice('Only you can see these working copies. Drafts do not appear in account notes or suspicious flags until published.', true)}<button class="btn secondary" data-action="add-note">${icon('plus', true)} Create a draft</button></div><div class="notes-grid">${
    state.reviewData
      .map((d) => {
        const n = d.note;
        return `<article class="note-card"><div class="between"><span class="badge">Private draft · ${n.tags.map(esc).join(', ')}</span><small class="muted">Revision ${d.revision}</small></div><p>${esc(n.text)}</p><div class="note-meta"><span>Updated ${stamp(d.updatedAt)}</span><span>Draft ${esc(n.id.slice(0, 8))}</span></div><div class="form-actions"><button class="btn ghost small" data-action="edit-draft" data-id="${n.id}">Edit draft</button><button class="btn danger small" data-action="delete-draft" data-id="${n.id}" data-value="${d.revision}">Delete draft</button><button class="btn primary small" data-action="publish-draft" data-id="${n.id}" data-value="${d.revision}">Publish note ${icon('check', true)}</button></div></article>`;
      })
      .join('') ||
    empty(
      'Room to think it through.',
      'Save a private draft while you gather details. Publish it when the note is ready.',
      '',
      'note',
    )
  }</div>`;
}
// Load the selected account, then open or refresh the employee review screen.
async function reviewAccount(id) {
  state.reviewed = await api(`/account?accountId=${id}`);
  state.reviewTab = 'transactions';
  if (location.hash === '#review') await navigate('review');
  else location.hash = 'review';
}
// Build a downloadable spreadsheet-style file from the filtered transaction list.
function exportCsv() {
  const rows = [
    [
      'Transaction ID',
      'Operation ID',
      'Account ID',
      'Counterparty ID',
      'Type',
      'Amount USD',
      'Resulting balance USD',
      'Date UTC',
    ],
    ...filteredTransactions().map((t) => [
      t.id,
      t.operationId,
      t.accountId,
      t.counterpartyAccountId || '',
      t.type,
      t.amount,
      t.resultingBalance,
      t.createdAt,
    ]),
  ];
  const csv = rows
    .map((row) => row.map((v) => `"${String(v).replaceAll('"', '""')}"`).join(','))
    .join('\r\n');
  const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv;charset=utf-8' })),
    a = document.createElement('a');
  a.href = url;
  a.download = `revature-transactions-${new Date().toISOString().slice(0, 10)}.csv`;
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
  toast('Your transaction export is ready.');
}
// Buttons carry a data-action label. This function matches that label to the right task.
// 9. BUTTON ACTIONS
// button is the clicked element. dataset reads its data-action, data-value, and data-id labels.
// Each matching case performs one task. break exits the switch; return exits the function.
async function clickAction(button) {
  const action = button.dataset.action,
    value = button.dataset.value,
    id = button.dataset.id;
  switch (action) {
    case 'view-ticket':
      await openTicket(id);
      break;
    case 'ticket-list':
      await navigate('tickets');
      break;
    case 'ticket-status': {
      const ticketId = state.ticketThread.ticket.id;
      const navigation = navigationId;
      await api('/ticket-status', { ticketId, status: value });
      if (navigation === navigationId) await openTicket(ticketId);
      break;
    }
    case 'auth-mode':
      resetToken = null;
      state.authMode = value;
      renderAuth();
      break;
    case 'auth-role':
      state.authRole = value;
      renderAuth();
      break;
    case 'toggle-password': {
      const input = $('#password');
      input.type = input.type === 'password' ? 'text' : 'password';
      button.setAttribute(
        'aria-label',
        input.type === 'password' ? 'Show password' : 'Hide password',
      );
      break;
    }
    case 'demo':
      button.disabled = true;
      try {
        state.session = await api('/demo', { role: value });
        state.search = '';
        state.filters = {};
        state.warnings = [];
        history.replaceState(null, '', isEmployee() ? '#directory' : '#overview');
        await navigate(isEmployee() ? 'directory' : 'overview');
      } finally {
        button.disabled = false;
      }
      break;
    case 'go':
      if (location.hash === `#${value}`) await navigate(value);
      else location.hash = value;
      break;
    case 'logout':
      await api('/logout', {});
      state.session = null;
      state.accounts = [];
      state.transactions = [];
      state.reviewed = null;
      state.selectedCustomer = null;
      state.customers = [];
      state.warnings = [];
      state.authMode = 'login';
      history.replaceState(null, '', location.pathname);
      renderAuth();
      break;
    case 'mobile-menu':
      $('.shell')?.classList.toggle('menu-open');
      break;
    case 'session-info':
      openModal(
        modalTop('You’re in good company.', 'Your current sign-in details.', 'shield') +
          `<dl class="summary-list"><div><dt>Signed in as</dt><dd>${esc(state.session.user.name)}</dd></div><div><dt>Access</dt><dd>${isEmployee() ? 'Employee workspace' : 'Personal banking'}</dd></div><div><dt>Session ends</dt><dd>${new Date(state.session.expiresAt).toLocaleTimeString()}</dd></div></dl>${notice('Always sign out when using a shared device.', true)}<div class="form-actions"><button class="btn primary" data-action="close-modal">Got it</button></div>`,
      );
      break;
    case 'suggest-tag': {
      const input = $('#tags', modal);
      const tags = input.value
        .split(',')
        .map((t) => t.trim())
        .filter(Boolean);
      if (!tags.includes(value)) tags.push(value);
      input.value = tags.join(', ');
      break;
    }
    case 'reset-note-filters':
      state.noteFilters = {};
      if (state.page === 'notes') state.noteResults = await api('/notes');
      else await loadReview();
      renderPage();
      break;
    case 'close-modal':
      closeModal();
      break;
    case 'open-account':
      openAccountModal();
      break;
    case 'money':
      moneyModal(value);
      break;
    case 'destination':
      state.destination = value;
      renderPage();
      break;
    case 'account-details':
      accountDetails(id);
      break;
    case 'view-history':
      closeModal();
      state.filters = { accountId: id };
      state.search = '';
      if (location.hash === '#activity') renderPage();
      else location.hash = 'activity';
      break;
    case 'close-account':
      openModal(
        modalTop(
          'Close this chapter?',
          `Account •• ${short(id)} will be permanently closed.`,
          'wallet',
        ) +
          notice(
            'A closed account cannot be reopened. Your transaction history will still be available.',
          ) +
          `<form data-form="close-account" data-id="${id}"><div class="form-error" role="alert"></div><div class="form-actions"><button type="button" class="btn secondary" data-action="close-modal">Keep account</button><button class="btn danger">Close account</button></div></form>`,
      );
      break;
    case 'refresh':
      await navigate(state.page);
      break;
    case 'reset-filters':
      state.filters = {};
      state.search = '';
      state.pageNumber = 0;
      renderPage();
      break;
    case 'clear-search':
      state.search = '';
      renderPage();
      break;
    case 'page-next':
      state.pageNumber++;
      renderPage();
      break;
    case 'page-back':
      state.pageNumber--;
      renderPage();
      break;
    case 'export':
      exportCsv();
      break;
    case 'customer-accounts':
      state.customerAccounts = await api(`/customer-accounts?customerId=${id}`);
      state.selectedCustomer = state.customers.find((c) => c.id === id);
      renderPage();
      break;
    case 'review-account':
      await reviewAccount(id);
      break;
    case 'review-tab':
      state.reviewTab = value;
      await loadReview();
      renderPage();
      break;
    case 'wire':
      wireModal();
      break;
    case 'status':
      statusModal();
      break;
    case 'add-note':
      await noteModal();
      break;
    case 'edit-draft':
      await noteModal(state.reviewData.find((d) => d.note.id === id));
      break;
    case 'delete-draft':
      openModal(
        modalTop(
          'Delete this private draft?',
          'This removes only your unpublished working copy.',
          'note',
        ) +
          `<form data-form="delete-draft" data-id="${id}" data-revision="${value}"><p class="muted">Published notes and financial history are retained.</p><div class="form-error" role="alert"></div><div class="form-actions"><button type="button" class="btn secondary" data-action="close-modal">Keep draft</button><button class="btn danger">Delete draft</button></div></form>`,
      );
      break;
    case 'publish-draft':
      openModal(
        modalTop(
          'Ready to make it part of the record?',
          'Publishing permanently locks this note.',
          'shield',
        ) +
          `<form data-form="publish-draft" data-id="${id}" data-revision="${value}">${notice('After publication this note cannot be edited or deleted. Corrections must be added as new notes.', true)}<div class="form-error" role="alert"></div><div class="form-actions"><button type="button" class="btn secondary" data-action="close-modal">Not yet</button><button class="btn primary">Publish note</button></div></form>`,
      );
      break;
    case 'resolve-flag':
      openModal(
        modalTop(
          'Bring this review to a close.',
          'Add the outcome of your investigation. The original flag is preserved.',
          'flag',
        ) +
          `<form data-form="resolve-flag" data-id="${id}"><div class="field"><label for="reason">Resolution explanation</label><textarea id="reason" name="reason" required maxlength="4000" placeholder="Describe what you found and why the review can be closed…"></textarea></div><div class="form-error" role="alert"></div><div class="form-actions"><button type="button" class="btn secondary" data-action="close-modal">Not now</button><button class="btn primary">Resolve review ${icon('check', true)}</button></div></form>`,
      );
      break;
  }
}
// One listener also handles buttons drawn later. closest finds the button when its icon was clicked.
document.addEventListener('click', (event) => {
  const button = event.target.closest('[data-action]');
  if (!button || button.disabled) return;
  event.preventDefault();
  Promise.resolve(clickAction(button)).catch((error) => toast(error.message, true));
});
// 10. FORM INPUT, CONFIRMATION, AND RESPONSES
// Catch obvious amount mistakes in the browser. Java still validates every submitted operation.
function validateAmount(value) {
  if (!/^\d+(\.\d{1,2})?$/.test(value) || cents(value) <= 0n)
    throw new Error('Enter a positive amount with up to two decimal places.');
}
// Convert date-only inputs to inclusive UTC boundaries, and reject a reversed range.
function dateParams(data) {
  if (data.from && data.to && data.from > data.to)
    throw new Error('The start date must be on or before the end date.');
  return {
    ...data,
    from: data.from ? `${data.from}T00:00:00Z` : '',
    to: data.to ? `${data.to}T23:59:59.999Z` : '',
  };
}
// Read the submitted form and call the matching API endpoint.
// Preview forms show a review first; the confirm form sends the actual money request.
async function submitForm(form, intent) {
  // Here kind identifies the form (such as money-preview); values contains its named inputs.
  // FormData reads the fields; Object.fromEntries turns them into an object.
  const kind = form.dataset.form,
    values = Object.fromEntries(new FormData(form));
  if (intent) values.intent = intent;
  // Keep the same request key when retrying this form instead of starting a new operation.
  form.dataset.requestKey ||= requestId();
  const key = form.dataset.requestKey;
  switch (kind) {
    case 'forgot-password':
      await api('/forgot-password', values);
      form.reset();
      toast('If the email matches a customer account, a reset link will be sent.');
      break;
    case 'reset-password':
    case 'change-password': {
      if (values.newPassword !== values.confirmPassword) throw new Error('New passwords must match.');
      const { newPassword, currentPassword } = values;
      if (kind === 'reset-password') await api('/reset-password', { token: resetToken, newPassword });
      else await api('/change-password', { currentPassword, newPassword }, key);
      resetToken = null;
      state.session = null;
      state.authMode = 'login';
      state.authRole = 'CUSTOMER';
      history.replaceState(null, '', location.pathname);
      renderAuth();
      toast('Password updated. Sign in with your new password.');
      break;
    }
    case 'create-ticket': {
      const navigation = navigationId;
      const ticket = await api('/tickets', values, key);
      if (navigation === navigationId) await openTicket(ticket.id);
      break;
    }
    case 'ticket-reply': {
      const ticketId = state.ticketThread.ticket.id;
      const navigation = navigationId;
      await api('/ticket-reply', { ticketId, ...values }, key);
      if (navigation === navigationId && state.ticketThread?.ticket.id === ticketId)
        await openTicket(ticketId);
      break;
    }
    case 'login':
      state.session = await api('/login', { ...values, role: state.authRole });
      form.reset();
      state.warnings = [];
      state.search = '';
      state.filters = {};
      history.replaceState(null, '', isEmployee() ? '#directory' : '#overview');
      await navigate(isEmployee() ? 'directory' : 'overview');
      break;
    case 'register':
      await api('/register', values);
      form.reset();
      state.authMode = 'login';
      state.authRole = 'CUSTOMER';
      renderAuth();
      toast('Your account is ready. Sign in to make yourself at home.');
      break;
    case 'global-search':
      state.search = values.q;
      state.pageNumber = 0;
      if (location.hash === '#activity') renderPage();
      else location.hash = 'activity';
      break;
    case 'profile':
      state.session.user = await api('/profile', values, key);
      toast('Your details are up to date.');
      await navigate('profile');
      break;
    case 'open-account':
      await api('/accounts', values, key);
      closeModal();
      toast('Your new account is open. Here’s to what’s next.');
      await navigate(state.page);
      break;
    // First submission: validate the input and open the review dialog, without sending money.
    case 'money-preview':
      validateAmount(values.amount);
      confirmMoney(form.dataset.kind, values);
      break;
    case 'transfer-preview':
      validateAmount(values.amount);
      if (values.sourceId === values.destinationId)
        throw new Error('Choose two different accounts.');
      confirmMoney('transfer', values);
      break;
    case 'wire-preview':
      validateAmount(values.amount);
      confirmMoney('wire', { ...values, sourceId: state.reviewed.id });
      break;
    // Second submission: send the saved operation after the customer confirms.
    case 'confirm-money': {
      const pending = pendingOperation;
      if (!pending) throw new Error('Please start this transaction again.');
      // A successful response means the payment completed. Keep its receipt even if refreshing fails.
      const result = await api(`/${pending.kind}`, pending.payload, pending.key);
      pendingOperation = null;
      try {
        if (isEmployee()) await loadReview();
        else await loadCustomer();
      } catch {
        state.warnings.push(
          'Your transaction completed successfully. We could not refresh the account view; review your activity when the connection returns. Do not repeat the completed transaction.',
        );
      }
      if (state.session) renderPage();
      const transaction = result[0];
      openModal(
        modalTop(
          'Right where it needs to be.',
          `Your ${pending.kind === 'wire' ? 'wire transfer' : pending.kind} is complete.`,
          'check',
        ) +
          `<div class="confirmation-amount mono">${money(pending.payload.amount)}</div><div class="confirmation-label">Completed successfully</div><dl class="summary-list"><div><dt>Operation reference</dt><dd>${esc(transaction.operationId)}</dd></div><div><dt>Resulting balance</dt><dd>${money(transaction.resultingBalance)}</dd></div><div><dt>Completed</dt><dd>${stamp(transaction.createdAt)}</dd></div></dl>${warningBanners()}<div class="form-actions"><button class="btn primary full" data-action="close-modal">Done ${icon('check', true)}</button></div>`,
      );
      break;
    }
    case 'close-account':
      await api('/close-account', { accountId: form.dataset.id }, key);
      closeModal();
      toast('Account closed. Your history is still available.');
      await navigate(state.page);
      break;
    case 'history-filters':
      dateParams(values);
      state.filters = values;
      state.pageNumber = 0;
      renderPage();
      break;
    case 'customer-search':
      state.customers = await api(`/customers?q=${encodeURIComponent(values.q)}`);
      state.customerQuery = values.q;
      state.selectedCustomer = null;
      renderPage();
      break;
    case 'review-search':
      await reviewAccount(values.accountId);
      break;
    case 'status':
      await api(
        '/status',
        {
          accountId: state.reviewed.id,
          status: state.reviewed.status === 'FROZEN' ? 'ACTIVE' : 'FROZEN',
          reason: values.reason,
        },
        key,
      );
      closeModal();
      toast('Account status updated.');
      await loadReview();
      renderPage();
      break;
    case 'add-note': {
      const draft = values.intent === 'draft';
      await api(
        draft ? '/drafts' : '/notes',
        {
          ...values,
          accountId: state.reviewed.id,
          tags: values.tags ? values.tags.split(',').map((t) => t.trim()) : [],
        },
        key,
      );
      closeModal();
      toast(
        draft
          ? 'Private draft saved.'
          : 'Note published. A little more context for the next person.',
      );
      state.reviewTab = draft ? 'drafts' : 'notes';
      await loadReview();
      renderPage();
      break;
    }
    case 'edit-draft':
      await api(
        '/update-draft',
        {
          ...values,
          draftId: form.dataset.id,
          revision: form.dataset.revision,
          tags: values.tags ? values.tags.split(',').map((t) => t.trim()) : [],
        },
        key,
      );
      closeModal();
      toast('Draft changes saved.');
      await loadReview();
      renderPage();
      break;
    case 'delete-draft':
      await api(
        '/delete-draft',
        { draftId: form.dataset.id, revision: form.dataset.revision },
        key,
      );
      closeModal();
      toast('Unpublished draft deleted.');
      await loadReview();
      renderPage();
      break;
    case 'publish-draft':
      await api(
        '/publish-draft',
        { draftId: form.dataset.id, revision: form.dataset.revision },
        key,
      );
      closeModal();
      toast('Note published and permanently preserved.');
      state.reviewTab = 'notes';
      await loadReview();
      renderPage();
      break;
    case 'resolve-flag':
      await api('/resolve-flag', { noteId: form.dataset.id, reason: values.reason }, key);
      closeModal();
      toast('Review resolved. The original note has been preserved.');
      await loadReview();
      renderPage();
      break;
    case 'note-filters': {
      const global = form.dataset.global === 'true';
      state.noteFilters = values;
      const params = dateParams({
        ...values,
        accountId: global ? values.accountId : state.reviewed.id,
      });
      const rows = await api(`/notes?${query(params)}`);
      if (global) state.noteResults = rows;
      else state.reviewData = rows;
      renderPage();
      break;
    }
    case 'log-filters':
      state.reviewData = await api(
        `/logs?${query({ accountId: state.reviewed.id, ...dateParams(values) })}`,
      );
      {
        const container = document.createElement('div');
        container.innerHTML = logsView();
        const old = form.parentElement.querySelector('.table-wrap, .empty-state');
        const replacement = container.querySelector('.table-wrap, .empty-state');
        if (old) old.replaceWith(replacement);
      }
      break;
  }
}
// Listen in one place for forms, including forms created after the page first loaded.
document.addEventListener('submit', async (event) => {
  // Handle this form with JavaScript instead of the browser's normal page submission.
  const form = event.target.closest('[data-form]');
  if (!form) return;
  event.preventDefault();
  if (form.dataset.busy === 'true') return;
  const error = $('.form-error', form);
  if (error) error.textContent = '';
  const intent = event.submitter?.name === 'intent' ? event.submitter.value : undefined;
  const button = event.submitter || $('button[type="submit"], button:not([type])', form),
    text = button?.innerHTML;
  form.dataset.busy = 'true';
  if (button) {
    button.disabled = true;
    button.textContent = 'One moment…';
  }
  try {
    await submitForm(form, intent);
  } catch (e) {
    if (error && form.isConnected) error.textContent = e.message;
    else toast(e.message, true);
  } finally {
    form.dataset.busy = 'false';
    if (button?.isConnected) {
      button.disabled = false;
      button.innerHTML = text;
    }
  }
});
// 11. SMALL INTERACTIONS AND STARTUP
// Updating the source selector removes that same account from own-account destinations.
document.addEventListener('change', (event) => {
  if (
    event.target.name === 'sourceId' &&
    state.destination === 'own' &&
    event.target.closest('[data-form="transfer-preview"]')
  ) {
    const form = event.target.form,
      dest = $('[name="destinationId"]', form),
      old = dest.value;
    dest.innerHTML = options(activeAccounts(), old, event.target.value);
  }
});
// The slash key focuses search unless the user is already typing into a form field.
document.addEventListener('keydown', (event) => {
  if (
    event.key === '/' &&
    state.session &&
    !['INPUT', 'TEXTAREA', 'SELECT'].includes(document.activeElement.tagName)
  ) {
    const input = $('.header-search input');
    if (input) {
      event.preventDefault();
      input.focus();
    }
  }
});
modal.addEventListener('click', (event) => {
  if (event.target === modal) {
    const rect = modal.getBoundingClientRect();
    if (
      event.clientX < rect.left ||
      event.clientX > rect.right ||
      event.clientY < rect.top ||
      event.clientY > rect.bottom
    )
      closeModal();
  }
});
function readResetLink() {
  const prefix = '#reset-password=';
  if (!location.hash.startsWith(prefix)) return false;
  resetToken = location.hash.slice(prefix.length);
  history.replaceState(null, '', location.pathname);
  state.authMode = 'reset';
  return true;
}

window.addEventListener('hashchange', () => {
  if (readResetLink()) {
    navigationId++;
    state.session = null;
    closeModal();
    renderAuth();
  } else navigate(location.hash.slice(1));
});

async function boot() {
  readResetLink();
  try {
    state.config = await api('/config');
    if (resetToken !== null) {
      renderAuth();
      return;
    }
    try {
      state.session = await api('/session');
    } catch (e) {
      if (e.status !== 401) throw e;
    }
    if (state.session) await navigate(location.hash.slice(1));
    else renderAuth();
  } catch (e) {
    app.innerHTML = `<main class="boot">${brand()}<h2>We couldn’t connect just yet.</h2><p>${esc(e.message)}</p><button class="btn secondary" data-action="reload">Try again</button></main>`;
    $('[data-action="reload"]').onclick = () => location.reload();
  }
}
boot();
