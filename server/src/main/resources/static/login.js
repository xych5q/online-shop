/* 买家登录页逻辑（US-18 / D-3）
   依赖接口：POST /api/buyers/login（D-2 已交付）、GET /api/buyers/me、POST /api/buyers/logout
   登录成功后 token 存 localStorage（auth.js），顶部显示用户名，刷新保持登录 */
const $ = (s) => document.querySelector(s);

function toast(msg, type) {
  const t = $('#toast');
  t.textContent = msg;
  t.className = 'toast show ' + (type || '');
  clearTimeout(t._timer);
  t._timer = setTimeout(() => (t.className = 'toast'), 2600);
}

async function api(path, opts) {
  const headers = { 'Content-Type': 'application/json' };
  const tk = buyerToken();
  if (tk) headers['X-Token'] = tk;
  const res = await fetch(path, {
    headers,
    ...opts,
    body: opts && opts.body ? JSON.stringify(opts.body) : undefined,
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(data.error || '请求失败');
  return data;
}

/* ---------- 登录态视图切换 ---------- */
function showLoggedIn(username) {
  $('#loginForm').style.display = 'none';
  $('#codeForm').style.display = 'none';
  $('#loginTabs').style.display = 'none';
  $('#loggedIn').style.display = 'block';
  $('#loggedName').textContent = username;
}

/* ---------- 登录方式切换（密码 / 手机号验证码） ---------- */
function setLoginTab(tab) {
  const codeMode = tab === 'code';
  document.querySelectorAll('[data-login-tab]').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.loginTab === tab);
  });
  $('#loginForm').style.display = codeMode ? 'none' : '';
  $('#codeForm').style.display = codeMode ? '' : 'none';
  $('#loginError').textContent = '';
  $('#loginCodeError').textContent = '';
}

async function initLoginPage() {
  if (sessionStorage.getItem('buyer_registered')) {
    sessionStorage.removeItem('buyer_registered');
    toast('注册成功，请登录', 'ok');
  }
  if (!buyerToken()) return;
  try {
    const data = await api('/api/buyers/me');
    saveBuyerSession(buyerToken(), data.buyer.username);
    showLoggedIn(data.buyer.username);
  } catch (e) {
    /* token 已失效：静默清掉本地登录态，回到登录表单 */
    clearBuyerSession();
  }
}

/* 登录成功后跳回来源页（详情页点「立即购买」会带 ?next=），否则回首页 */
function nextUrl() {
  const next = new URLSearchParams(location.search).get('next');
  if (next && next.charAt(0) === '/' && next.charAt(1) !== '/') return next;
  return '/';
}

/* ---------- 登录 ---------- */
async function submitLogin() {
  const username = $('#loginUser').value.trim();
  const password = $('#loginPass').value;
  const err = $('#loginError');
  err.textContent = '';
  if (!username || !password) {
    err.textContent = '请输入用户名与密码';
    return;
  }
  try {
    const data = await api('/api/buyers/login', { method: 'POST', body: { username, password } });
    saveBuyerSession(data.token, data.username);
    toast('登录成功', 'ok');
    setTimeout(() => { location.href = nextUrl(); }, 700);
  } catch (e) {
    err.textContent = e.message;
  }
}

/* ---------- 手机号验证码登录（D5-2 / T17） ---------- */
let codeTimer = null;

function startCodeCountdown() {
  const btn = $('#sendCodeBtn');
  if (codeTimer) clearInterval(codeTimer);
  let left = 60;
  btn.disabled = true;
  const tick = () => {
    if (left <= 0) {
      clearInterval(codeTimer);
      codeTimer = null;
      btn.disabled = false;
      btn.textContent = '重新获取';
      return;
    }
    btn.textContent = `${left}s 后重发`;
    left -= 1;
  };
  tick();
  codeTimer = setInterval(tick, 1000);
}

async function sendLoginCode() {
  const phone = $('#loginPhone').value.trim();
  const err = $('#loginCodeError');
  err.textContent = '';
  if (!phone) {
    err.textContent = '请输入手机号';
    return;
  }
  const btn = $('#sendCodeBtn');
  btn.disabled = true;
  try {
    const data = await api('/api/buyers/send-code', { method: 'POST', body: { phone } });
    const hint = $('#loginCodeHint');
    hint.textContent = `演示验证码：${data.demoCode}（${Math.round((data.expiresInSeconds || 300) / 60)} 分钟内有效，登录一次后失效）`;
    hint.classList.add('ok-msg');
    toast('验证码已生成', 'ok');
    startCodeCountdown();
  } catch (e) {
    btn.disabled = false;
    err.textContent = e.message;
  }
}

async function submitCodeLogin() {
  const phone = $('#loginPhone').value.trim();
  const code = $('#loginCode').value.trim();
  const err = $('#loginCodeError');
  err.textContent = '';
  if (!phone || !code) {
    err.textContent = '请输入手机号与验证码';
    return;
  }
  try {
    const data = await api('/api/buyers/login-by-code', { method: 'POST', body: { phone, code } });
    saveBuyerSession(data.token, data.username);
    toast('登录成功', 'ok');
    setTimeout(() => { location.href = nextUrl(); }, 700);
  } catch (e) {
    err.textContent = e.message;
  }
}

document.querySelectorAll('[data-login-tab]').forEach((btn) => {
  btn.addEventListener('click', () => setLoginTab(btn.dataset.loginTab));
});
$('#sendCodeBtn').addEventListener('click', sendLoginCode);
$('#loginCodeSubmit').addEventListener('click', submitCodeLogin);
$('#loginCode').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') submitCodeLogin();
});
$('#loginSubmit').addEventListener('click', submitLogin);
$('#loginPass').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') submitLogin();
});
$('#logoutBtn').addEventListener('click', buyerLogout);

initLoginPage();
