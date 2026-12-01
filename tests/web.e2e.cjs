const { test, before, after } = require('node:test');
const assert = require('node:assert/strict');
const { chromium, request } = require('playwright');
const fs = require('node:fs/promises');
const path = require('node:path');
const crypto = require('node:crypto');
const baseURL = process.env.BANK_WEB_URL || 'http://127.0.0.1:8080';
const suffix = crypto.randomBytes(5).toString('hex');
const username = `web.${suffix}`, recipientName = `recipient.${suffix}`, password = crypto.randomBytes(20).toString('base64url');
let browser, checkingId, savingsId, recipientId;
const errors = [];
async function pageFor(viewport = { width: 1440, height: 1050 }) {
  const context = await browser.newContext({ viewport, timezoneId: 'America/New_York', acceptDownloads: true });
  const page = await context.newPage();
  page.on('pageerror', error => errors.push(error.message));
  page.on('console', message => { if (message.type() === 'error' && /Content Security Policy|Refused to|Uncaught/i.test(message.text())) errors.push(message.text()); });
  await page.goto(baseURL); await page.getByRole('heading', { name: 'Welcome back.' }).waitFor(); return { page, context };
}
async function login(page, user = username) {
  await page.getByLabel('Username', { exact: true }).fill(user); await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Sign in to your account' }).click(); await page.getByRole('heading', { name: /Good (morning|afternoon|evening)/ }).waitFor();
}
async function demo(page, role) { await page.getByRole('button', { name: role === 'CUSTOMER' ? 'Customer demo' : 'Employee demo', exact: true }).click(); await page.getByRole('heading', { name: role === 'CUSTOMER' ? /Good (morning|afternoon|evening)/ : 'A little care. A better banking day.' }).waitFor(); }
async function ready(page) { await page.locator('#content > .loading').waitFor({ state: 'hidden' }); }
async function done(page) { await page.getByRole('button', { name: 'Done', exact: true }).click(); }
async function openAccount(page, type) {
  await page.getByRole('button', { name: 'Open account', exact: true }).first().click();
  await page.getByLabel('Account type', { exact: true }).selectOption(type);
  await page.getByRole('dialog').getByRole('button', { name: 'Open account', exact: true }).click(); await page.getByRole('dialog').waitFor({ state: 'hidden' }); await ready(page);
}
async function session(page) { return page.evaluate(async () => (await (await fetch('/api/session')).json()).value); }
async function accounts(page) { return page.evaluate(async () => (await (await fetch('/api/accounts')).json()).value); }
async function navigate(page, title, heading) { await page.getByRole('link', { name: title, exact: true }).first().click(); await page.getByRole('heading', { name: heading }).waitFor(); await ready(page); }
before(async () => {
  browser = await chromium.launch({ executablePath: process.env.CHROMIUM_PATH || (require('node:fs').existsSync('/usr/bin/chromium') ? '/usr/bin/chromium' : undefined), headless: true, args: ['--no-sandbox'] });
  await fs.mkdir(path.join('test-results'), { recursive: true });
  const api = await request.newContext({ baseURL });
  const configuration = await api.get('/api/config'); assert.equal((await configuration.json()).value.demoEnabled, true, 'Start --web-demo for the browser suite.');
  let response = await api.post('/api/register', { data: { username: recipientName, name: 'Browser Recipient', email: `${recipientName}@example.test`, password } }); assert.equal(response.status(), 201);
  response = await api.post('/api/login', { data: { role: 'CUSTOMER', username: recipientName, password } }); const identity = (await response.json()).value;
  response = await api.post('/api/accounts', { data: { type: 'CHECKING' }, headers: { 'X-CSRF-Token': identity.csrfToken, 'Idempotency-Key': crypto.randomUUID() } });
  assert.equal(response.status(), 200); recipientId = (await response.json()).value.id; await api.dispose();
});
after(async () => { if (browser) await browser.close(); assert.deepEqual(errors, [], 'Browser should not have JavaScript or CSP errors.'); });
test('desktop dashboard loads real demo data and all frontend assets', async () => {
  const { page, context } = await pageFor();
  await page.screenshot({ path: 'test-results/sign-in.png', fullPage: true });
  await demo(page, 'CUSTOMER');
  assert.ok((await page.locator('.account-tile').count()) >= 2);
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false);
  await page.screenshot({ path: 'test-results/dashboard.png', fullPage: true }); await context.close();
});
test('registration, checking/savings, deposit, withdrawal, and own-account transfer', async () => {
  const { page, context } = await pageFor();
  await page.getByRole('button', { name: 'Create an account', exact: true }).click();
  await page.getByLabel('Full name', { exact: true }).fill('Taylor Browser'); await page.getByLabel('Username', { exact: true }).fill(username);
  await page.getByLabel('Email address', { exact: true }).fill(`${username}@example.test`); await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: 'Create your account' }).click(); await page.getByRole('heading', { name: 'Welcome back.' }).waitFor();
  await login(page); await openAccount(page, 'CHECKING'); await openAccount(page, 'SAVINGS');
  const list = await accounts(page); checkingId = list.find(a => a.type === 'CHECKING').id; savingsId = list.find(a => a.type === 'SAVINGS').id;
  await page.getByRole('button', { name: 'Add money', exact: true }).click(); await page.getByLabel('Account', { exact: true }).selectOption(checkingId); await page.getByLabel('Amount', { exact: false }).fill('250.00');
  await page.getByRole('button', { name: 'Review deposit', exact: true }).click(); await page.getByRole('button', { name: 'Confirm deposit', exact: true }).click(); await page.getByRole('heading', { name: 'Right where it needs to be.' }).waitFor(); await done(page);
  await page.getByRole('button', { name: 'Withdraw', exact: true }).click(); await page.getByLabel('Account', { exact: true }).selectOption(checkingId); await page.getByLabel('Amount', { exact: false }).fill('30.00');
  await page.getByRole('button', { name: 'Review withdrawal', exact: true }).click(); await page.getByRole('button', { name: 'Confirm withdrawal', exact: true }).click(); await page.getByRole('heading', { name: 'Right where it needs to be.' }).waitFor(); await done(page);
  await navigate(page, 'Transfer money', 'Put your money in motion.');
  await page.getByLabel('From account', { exact: true }).selectOption(checkingId); await page.getByLabel('To account', { exact: true }).selectOption(savingsId); await page.getByLabel('Amount', { exact: false }).fill('40.00');
  await page.getByRole('button', { name: 'Review transfer', exact: true }).click(); await page.getByRole('button', { name: 'Confirm transfer', exact: true }).click(); await page.getByRole('heading', { name: 'Right where it needs to be.' }).waitFor(); await done(page);
  const balances = await accounts(page); assert.equal(balances.find(a => a.id === checkingId).balance, '180.00'); assert.equal(balances.find(a => a.id === savingsId).balance, '40.00');
  await context.close();
});
test('cross-customer transfer, overdraft error, filtering, and CSV export', async () => {
  const { page, context } = await pageFor(); await login(page); await navigate(page, 'Transfer money', 'Put your money in motion.');
  await page.getByRole('button', { name: 'Another customer', exact: true }).click();
  await page.getByLabel('From account', { exact: true }).selectOption(checkingId); await page.getByLabel('Recipient account ID', { exact: true }).fill(recipientId); await page.getByLabel('Amount', { exact: false }).fill('20.00');
  await page.getByRole('button', { name: 'Review transfer', exact: true }).click(); await page.getByRole('button', { name: 'Confirm transfer', exact: true }).click(); await page.getByRole('heading', { name: 'Right where it needs to be.' }).waitFor(); await done(page);
  assert.equal((await accounts(page)).find(a => a.id === checkingId).balance, '160.00');
  await page.getByLabel('From account', { exact: true }).selectOption(checkingId); await page.getByLabel('Recipient account ID', { exact: true }).fill(recipientId); await page.getByLabel('Amount', { exact: false }).fill('999999.00'); await page.getByRole('button', { name: 'Review transfer', exact: true }).click(); await page.getByRole('button', { name: 'Confirm transfer', exact: true }).click();
  await page.getByRole('dialog').getByText('Insufficient funds.', { exact: true }).waitFor(); await page.getByRole('button', { name: 'Close dialog', exact: true }).click();
  await navigate(page, 'Transactions', 'Every little detail.'); await page.getByLabel('Transaction type', { exact: true }).selectOption('TRANSFER_OUT'); await page.getByRole('button', { name: 'Apply filters', exact: true }).click();
  assert.equal(await page.locator('tbody tr').count(), 2);
  const downloaded = page.waitForEvent('download'); await page.getByRole('button', { name: 'Export CSV', exact: true }).click(); const download = await downloaded;
  const csv = await fs.readFile(await download.path(), 'utf8'); assert.match(csv, /TRANSFER_OUT/); assert.match(csv, /20.00/); assert.doesNotMatch(csv, /WITHDRAWAL/);
  await context.close();
});
test('profile edits persist after reload and sign out revokes access', async () => {
  const { page, context } = await pageFor(); await login(page); await navigate(page, 'My profile', 'The details that make you, you.');
  await page.getByLabel('Full name', { exact: true }).fill('Taylor Updated'); await page.getByRole('button', { name: 'Save changes', exact: true }).click();
  await page.getByRole('heading', { name: 'Taylor Updated', exact: true }).waitFor(); await page.reload(); await page.getByRole('heading', { name: 'Taylor Updated', exact: true }).waitFor();
  await page.getByRole('button', { name: 'Sign out', exact: true }).click(); await page.getByRole('heading', { name: 'Welcome back.' }).waitFor();
  assert.equal(await page.evaluate(async () => (await fetch('/api/accounts')).status), 401); await context.close();
});
test('employee customer lookup, wire, freeze/unfreeze, notes, flags, filters, and logs', async () => {
  const { page, context } = await pageFor(); await demo(page, 'EMPLOYEE');
  await page.getByLabel('Search customers', { exact: true }).fill(username); await page.getByRole('button', { name: 'Search', exact: true }).click();
  await page.getByRole('heading', { name: 'Taylor Updated', exact: true }).waitFor(); await page.getByRole('button', { name: 'View accounts', exact: true }).click();
  await page.getByRole('button', { name: `View Checking account ${checkingId.padStart(4, '0')}`, exact: true }).click(); await page.getByRole('heading', { name: 'The full picture. In one place.' }).waitFor(); await ready(page);
  await page.getByRole('button', { name: 'Wire transfer', exact: true }).click(); await page.getByLabel('Recipient account ID', { exact: true }).fill(recipientId); await page.getByLabel('Amount', { exact: false }).fill('5.00'); await page.getByLabel('Reason and requesting customer', { exact: true }).fill('Taylor requested a test wire.');
  await page.getByRole('button', { name: 'Review wire', exact: true }).click(); await page.getByRole('button', { name: 'Confirm wire transfer', exact: true }).click(); await page.getByRole('heading', { name: 'Right where it needs to be.' }).waitFor(); await done(page);
  await page.getByRole('button', { name: 'Freeze', exact: true }).click(); await page.getByLabel('Freeze reason', { exact: true }).fill('Customer requested a temporary account review.'); await page.getByRole('button', { name: 'Freeze account', exact: true }).click(); await page.getByRole('button', { name: 'Unfreeze', exact: true }).waitFor();
  await page.getByRole('button', { name: 'Unfreeze', exact: true }).click(); await page.getByLabel('Review outcome', { exact: true }).fill('Verified customer identity.'); await page.getByRole('button', { name: 'Unfreeze account', exact: true }).click(); await page.getByRole('button', { name: 'Freeze', exact: true }).waitFor();
  await page.getByRole('button', { name: 'Add note', exact: true }).click(); await page.getByLabel('Tags · Required', { exact: true }).fill('Suspicious Activity, follow-up-required'); await page.getByLabel('Note', { exact: true }).fill('Browser test review flag.'); await page.getByLabel('Tags', { exact: false }).fill('browser, review, suspicious-activity'); await page.getByRole('button', { name: 'Save note', exact: true }).click(); await page.getByText('Browser test review flag.', { exact: true }).waitFor();
  await page.getByRole('button', { name: 'Resolve review', exact: true }).click(); await page.getByLabel('Resolution explanation', { exact: true }).fill('Reviewed and confirmed test activity.'); await page.getByRole('dialog').getByRole('button', { name: 'Resolve review', exact: true }).click(); await page.getByText('Review resolved', { exact: true }).waitFor();
  await page.getByLabel('Filter tags', { exact: true }).fill('wire-transfer'); await page.getByRole('button', { name: 'Filter notes', exact: true }).click(); await page.getByText('Taylor requested a test wire.', { exact: true }).waitFor(); await page.waitForFunction(() => document.querySelectorAll('.note-card').length === 1); assert.equal(await page.locator('.note-card').count(), 1);
  await page.getByRole('tab', { name: 'Activity log', exact: true }).click(); await page.getByLabel('Action type', { exact: true }).selectOption('WIRE_TRANSFER'); await page.getByRole('button', { name: 'Filter log', exact: true }).click();
  await page.getByText('Wire Transfer', { exact: true }).waitFor(); await page.waitForFunction(() => document.querySelectorAll('tbody tr').length === 1); assert.equal(await page.locator('tbody tr').count(), 1);
  await page.screenshot({ path: 'test-results/employee-workspace.png', fullPage: true });
  await navigate(page, 'Open reviews', 'Give the right things your attention.'); assert.equal(await page.locator(`.account-tile button[data-id="${checkingId}"]`).count(), 0);
  await context.close();
});
test('mobile navigation, transfer form, and account cards fit a phone viewport', async () => {
  const { page, context } = await pageFor({ width: 390, height: 844 }); await demo(page, 'CUSTOMER');
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false);
  await page.screenshot({ path: 'test-results/mobile-dashboard.png', fullPage: true });
  await page.getByRole('button', { name: 'Open navigation', exact: true }).click(); await page.getByRole('link', { name: 'Transfer money', exact: true }).click();
  await page.getByRole('heading', { name: 'Put your money in motion.' }).waitFor(); assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false);
  await page.screenshot({ path: 'test-results/mobile-transfer.png', fullPage: true }); await context.close();
});

test('successful money movement still shows its receipt if a later refresh fails', async () => {
  const { page, context } = await pageFor(); await login(page);
  const beforeBalance = Number((await accounts(page)).find(a => a.id === checkingId).balance);
  await page.getByRole('button', { name: 'Add money', exact: true }).click();
  await page.getByLabel('Account', { exact: true }).selectOption(checkingId); await page.getByLabel('Amount', { exact: false }).fill('1.00');
  await page.getByRole('button', { name: 'Review deposit', exact: true }).click();
  await page.route('**/api/accounts', route => route.fulfill({ status: 503, contentType: 'application/json', body: JSON.stringify({ error: 'Account view temporarily unavailable.' }) }));
  await page.getByRole('button', { name: 'Confirm deposit', exact: true }).click();
  await page.getByRole('heading', { name: 'Right where it needs to be.' }).waitFor();
  await page.getByRole('dialog').getByText(/Your transaction completed successfully/).waitFor();
  await page.unroute('**/api/accounts');
  assert.equal(Number((await accounts(page)).find(a => a.id === checkingId).balance), beforeBalance + 1);
  await context.close();
});

test('employee-private drafts support CRUD and become immutable on publication', async () => {
  const { page, context } = await pageFor(); await demo(page, 'EMPLOYEE');
  await navigate(page, 'Account review', 'The full picture. In one place.');
  await page.getByLabel('Account ID', { exact: true }).fill(checkingId); await page.getByRole('button', { name: 'Review account', exact: true }).click(); await page.getByRole('tab', { name: 'My drafts', exact: true }).waitFor();
  const original = `Unpublished review ${suffix} <img src=x onerror=alert(1)>`;
  await page.getByRole('button', { name: 'Add note', exact: true }).click(); await page.getByLabel('Tags · Required', { exact: true }).fill('Suspicious Activity, follow-up-required'); await page.getByLabel('Note', { exact: true }).fill(original);
  await page.getByRole('button', { name: 'Save private draft', exact: true }).click(); await page.getByText(original, { exact: true }).waitFor();
  assert.equal(await page.locator('.note-card img').count(), 0);
  const draft = await page.evaluate(async id => (await (await fetch(`/api/drafts?accountId=${id}`)).json()).value[0], checkingId);
  assert.ok(draft?.note?.id);
  const publishedBefore = await page.evaluate(async id => (await (await fetch(`/api/notes?accountId=${id}`)).json()).value, checkingId);
  assert.equal(publishedBefore.some(n => n.id === draft.note.id), false);
  const flagsBefore = await page.evaluate(async () => (await (await fetch('/api/flags')).json()).value); assert.equal(flagsBefore.includes(checkingId), false);
  await page.getByRole('button', { name: 'Edit draft', exact: true }).click(); await page.getByLabel('Note', { exact: true }).fill(`Reviewed working copy ${suffix}`); await page.getByRole('button', { name: 'Save draft changes', exact: true }).click(); await page.getByText(`Reviewed working copy ${suffix}`, { exact: true }).waitFor();
  await page.getByRole('button', { name: 'Publish note', exact: true }).click(); await page.getByRole('dialog').getByRole('button', { name: 'Publish note', exact: true }).click();
  await page.getByRole('tab', { name: 'Account notes', exact: true }).waitFor(); await page.getByText(`Reviewed working copy ${suffix}`, { exact: true }).waitFor();
  const refused = await page.evaluate(async ({ id, csrf }) => {
    const response = await fetch('/api/delete-draft', { method: 'POST', headers: { 'Content-Type': 'application/json', 'X-CSRF-Token': csrf, 'Idempotency-Key': crypto.randomUUID() }, body: JSON.stringify({ draftId: id, revision: '2' }) }); return response.status;
  }, { id: draft.note.id, csrf: (await session(page)).csrfToken }); assert.ok([404, 409].includes(refused));
  await page.getByRole('button', { name: 'Add note', exact: true }).click(); await page.getByLabel('Note', { exact: true }).fill(`Discarded working copy ${suffix}`); await page.getByLabel('Tags · Required', { exact: true }).fill('general'); await page.getByRole('button', { name: 'Save private draft', exact: true }).click(); await page.getByText(`Discarded working copy ${suffix}`, { exact: true }).waitFor();
  await page.getByRole('button', { name: 'Delete draft', exact: true }).click(); await page.getByRole('dialog').getByRole('button', { name: 'Delete draft', exact: true }).click(); await page.getByRole('heading', { name: 'Room to think it through.', exact: true }).waitFor();
  const permanent = await page.evaluate(async id => (await (await fetch(`/api/notes?accountId=${id}`)).json()).value, checkingId); assert.ok(permanent.some(n => n.id === draft.note.id && n.text === `Reviewed working copy ${suffix}`));
  await context.close();
});
test('employee tag suggestions, normalization, cross-account any/all searches, and customer denial', async () => {
  const { page, context } = await pageFor(); await demo(page, 'EMPLOYEE');
  await navigate(page, 'Account review', 'The full picture. In one place.');
  await page.getByLabel('Account ID', { exact: true }).fill(checkingId);
  await page.getByRole('button', { name: 'Review account', exact: true }).click();
  await page.getByRole('button', { name: 'Add note', exact: true }).click();
  await page.getByRole('button', { name: 'customer-request', exact: true }).click();
  assert.equal(await page.getByLabel('Tags · Required', { exact: true }).inputValue(), 'customer-request');
  const text = `Cross-account tagged note ${suffix}`;
  await page.getByLabel('Note', { exact: true }).fill(text);
  await page.getByLabel('Tags · Required', { exact: true }).fill(' Customer Request , customer-request, New Topic ');
  await page.getByRole('button', { name: 'Save note', exact: true }).click();
  await page.getByText(text, { exact: true }).waitFor();
  const card = page.locator('.note-card').filter({ hasText: text });
  assert.equal(await card.locator('.tag').count(), 2);
  await card.getByText('new-topic', { exact: true }).waitFor();
  await navigate(page, 'Search notes', 'Search internal notes');
  await page.getByLabel('Filter tags', { exact: true }).fill('Customer Request,new-topic');
  await page.getByLabel('Tag matching', { exact: true }).selectOption('ALL');
  await page.getByRole('button', { name: 'Filter notes', exact: true }).click();
  await page.waitForFunction(expected => { const cards = document.querySelectorAll('.note-card'); return cards.length === 1 && cards[0].textContent.includes(expected); }, text);
  assert.equal(await page.locator('.note-card').count(), 1);
  await page.getByLabel('Account ID', { exact: true }).fill(recipientId);
  await page.getByRole('button', { name: 'Filter notes', exact: true }).click();
  await page.getByRole('heading', { name: 'No matching notes', exact: true }).waitFor();
  await page.getByLabel('Account ID', { exact: true }).fill('');
  await page.getByLabel('Filter tags', { exact: true }).fill('new-topic,nonexistent-topic');
  await page.getByLabel('Tag matching', { exact: true }).selectOption('ANY');
  await page.getByRole('button', { name: 'Filter notes', exact: true }).click();
  await page.getByText(text, { exact: true }).waitFor();
  const suggestions = await page.evaluate(async () => (await (await fetch('/api/tags')).json()).value);
  assert.ok(suggestions.includes('new-topic'));
  await page.getByRole('button', { name: 'Sign out', exact: true }).click();
  await page.getByRole('heading', { name: 'Welcome back.' }).waitFor();
  await login(page);
  assert.equal(await page.evaluate(async () => (await fetch('/api/notes?tags=new-topic')).status), 403);
  assert.equal(await page.evaluate(async () => (await fetch('/api/tags')).status), 403);
  await context.close();
});

test('a customer ticket receives an employee reply and can be closed and reopened', async () => {
  const customer = await pageFor();
  const staff = await pageFor();
  const subject = `Browser question ${suffix}`;
  try {
    await login(customer.page);
    await navigate(customer.page, 'Help tickets', 'Help tickets');
    await customer.page.getByLabel('Subject', { exact: true }).fill(subject);
    await customer.page.getByLabel('Message', { exact: true }).fill('Where can I find my history?');
    await customer.page.getByRole('button', { name: 'Submit ticket' }).click();
    await customer.page.getByRole('heading', { name: subject }).waitFor();
    await customer.page.getByText(/Ticket #\d+ · Open/).waitFor();

    await demo(staff.page, 'EMPLOYEE');
    await navigate(staff.page, 'Help tickets', 'Help tickets');
    const row = staff.page.locator('.ticket-thread > .between').filter({ hasText: subject });
    await row.getByRole('button', { name: 'View ticket' }).click();
    await staff.page.getByLabel('Reply', { exact: true }).fill('Select Transactions in the menu.');
    await staff.page.getByRole('button', { name: 'Send reply' }).click();
    await staff.page.getByText('Select Transactions in the menu.').waitFor();
    await staff.page.getByRole('button', { name: 'Close ticket' }).click();
    await staff.page.getByRole('button', { name: 'Reopen ticket' }).waitFor();

    await customer.page.getByRole('button', { name: 'All tickets' }).click();
    await customer.page.getByRole('button', { name: 'View ticket' }).click();
    await customer.page.getByText(/Ticket #\d+ · Closed/).waitFor();
    await customer.page.getByText('Select Transactions in the menu.').waitFor();

    await staff.page.getByRole('button', { name: 'Reopen ticket' }).click();
    await staff.page.getByText(/Ticket #\d+ · Open/).waitFor();
  } finally {
    await customer.context.close();
    await staff.context.close();
  }
});

test('customer changes a password and uses a Mailpit reset link once', {
  skip: !process.env.BANK_TEST_MAILPIT_URL && 'Set BANK_TEST_MAILPIT_URL to enable the local inbox test.',
}, async () => {
  const { page, context } = await pageFor();
  const inbox = await request.newContext({ baseURL: process.env.BANK_TEST_MAILPIT_URL });
  const email = `${recipientName}@example.test`;
  const changed = crypto.randomBytes(20).toString('base64url');
  const reset = crypto.randomBytes(20).toString('base64url');
  try {
    await login(page, recipientName);
    await navigate(page, 'My profile', 'The details that make you, you.');
    await page.getByLabel('Current password', { exact: true }).fill(password);
    await page.getByLabel('New password', { exact: true }).fill(changed);
    await page.getByLabel('Confirm new password', { exact: true }).fill(changed);
    await page.getByRole('button', { name: 'Change password', exact: true }).click();
    await page.getByRole('heading', { name: 'Welcome back.' }).waitFor();
    assert.equal((await page.request.get(baseURL + '/api/session')).status(), 401);

    await page.getByRole('button', { name: 'Forgot password?' }).click();
    await page.getByLabel('Email address', { exact: true }).fill(email);
    await page.getByRole('button', { name: 'Send reset link' }).click();
    await page.getByText('If the email matches a customer account, a reset link will be sent.').waitFor();
    let message;
    for (let attempt = 0; attempt < 30 && !message; attempt++) {
      const results = await inbox.get('/api/v1/search', { params: { query: 'to:' + email } });
      assert.equal(results.status(), 200);
      message = (await results.json()).messages[0];
      if (!message) await new Promise(resolve => setTimeout(resolve, 100));
    }
    assert.ok(message, 'A reset email arrived in Mailpit.');
    const response = await inbox.get('/api/v1/message/' + message.ID);
    assert.equal(response.status(), 200);
    const link = (await response.json()).Text.match(/https?:\/\/\S+#reset-password=[\w-]{43}/)?.[0];
    assert.ok(link, 'The reset email contains the browser link.');

    await page.goto(link);
    await page.getByRole('heading', { name: 'Set a new password' }).waitFor();
    await page.getByLabel('New password', { exact: true }).fill(reset);
    await page.getByLabel('Confirm new password', { exact: true }).fill(reset);
    await page.getByRole('button', { name: 'Reset password', exact: true }).click();
    await page.getByRole('heading', { name: 'Welcome back.' }).waitFor();
    const replay = await page.request.post(baseURL + '/api/reset-password', {
      data: { token: new URL(link).hash.split('=')[1], newPassword: changed },
    });
    assert.equal(replay.status(), 400);
    await page.getByLabel('Username', { exact: true }).fill(recipientName);
    await page.getByLabel('Password', { exact: true }).fill(reset);
    await page.getByRole('button', { name: 'Sign in to your account' }).click();
    await page.getByRole('heading', { name: /Good (morning|afternoon|evening)/ }).waitFor();
  } finally {
    await inbox.dispose();
    await context.close();
  }
});
