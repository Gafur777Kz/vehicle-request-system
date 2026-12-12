// токен живёт только в этой переменной: не в localStorage, не в URL и не на странице
let accessToken = null;

const $ = (id) => document.getElementById(id);

// любой запрос к API: свой X-Correlation-Id и Bearer-токен, если мы вошли
async function api(method, path, body) {
    const headers = { 'X-Correlation-Id': crypto.randomUUID() };
    if (body !== undefined) {
        headers['Content-Type'] = 'application/json';
    }
    if (accessToken) {
        headers['Authorization'] = 'Bearer ' + accessToken;
    }
    const response = await fetch(path, {
        method: method,
        headers: headers,
        body: body === undefined ? undefined : JSON.stringify(body)
    });
    let data = null;
    try {
        data = await response.json();
    } catch (e) {
        data = null; // пустое тело, например 204
    }
    return { status: response.status, data: data };
}

// панель справа внизу: HTTP-статус и статус заявки, при ошибке - code, message, correlationId
function show(title, result, note) {
    const lines = [title, 'HTTP ' + result.status];
    const d = result.data || {};
    const ok = result.status < 400;
    if (ok) {
        if (d.businessKey) lines.push('request: ' + d.businessKey);
        if (d.status) lines.push('status: ' + d.status);
    } else {
        lines.push('code: ' + d.code);
        lines.push('message: ' + d.message);
        lines.push('correlationId: ' + d.correlationId);
    }
    if (note) lines.push(note);
    $('result').textContent = lines.join('\n');
    $('response-code').textContent = result.status;
    $('response-code').className = 'code-pill ' + (ok ? 'ok' : 'error');
    $('response').classList.remove('collapsed');
}

// свернуть / развернуть панель ответа
$('response-toggle').addEventListener('click', () => {
    $('response').classList.toggle('collapsed');
});

// карточка заявки и шаги DRAFT -> SUBMITTED -> APPROVED
const ORDER = ['DRAFT', 'SUBMITTED', 'APPROVED'];

function showRequest(d) {
    $('d-key').textContent = d.businessKey;
    $('d-purpose').textContent = d.purpose;
    $('d-status').textContent = d.status;
    $('d-status').className = 'status ' + d.status;
    const reached = ORDER.indexOf(d.status);
    document.querySelectorAll('#steps li').forEach((li, i) => {
        li.classList.toggle('done', reached >= 0 && i <= reached);
    });
}

function requestId() {
    return $('request-id').value.trim();
}

function message(id, text, kind) {
    $(id).textContent = text;
    $(id).className = 'form-msg ' + (kind || '');
}

// переключение между формой входа и формой смены пароля
function showChangeForm(username) {
    $('login-form').classList.add('hidden');
    $('change-form').classList.remove('hidden');
    $('ch-username').value = username || '';
    message('change-msg', '');
}

function showLoginForm() {
    $('change-form').classList.add('hidden');
    $('login-form').classList.remove('hidden');
}

$('show-change').addEventListener('click', (e) => { e.preventDefault(); showChangeForm($('username').value); });
$('show-login').addEventListener('click', (e) => { e.preventDefault(); showLoginForm(); });

// вход: POST /api/v1/auth/login, потом GET /api/me чтобы показать имя и роль
$('login-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    const username = $('username').value;
    const login = await api('POST', '/api/v1/auth/login', {
        username: username,
        password: $('password').value
    });
    $('password').value = '';
    show('POST /api/v1/auth/login', login);

    if (login.status === 403 && login.data && login.data.code === 'PASSWORD_CHANGE_REQUIRED') {
        showChangeForm(username);
        message('change-msg', 'Your password is temporary. Set a new one.', 'error');
        return;
    }
    if (login.status !== 200) {
        message('login-msg', login.data ? login.data.message : 'login failed', 'error');
        return;
    }

    accessToken = login.data.accessToken;
    const me = await api('GET', '/api/me');
    const roles = me.data.authorities.map((a) => a.replace('ROLE_', ''));
    $('me-name').textContent = me.data.username;
    $('me-role').textContent = roles.join(', ');
    $('me-expires').textContent = (login.data.expiresIn / 60) + ' min';
    // approve видит только руководитель
    $('approve').classList.toggle('hidden', !roles.includes('MANAGER'));

    message('login-msg', '');
    $('guest-view').classList.add('hidden');
    $('app-view').classList.remove('hidden');
    $('user-box').classList.remove('hidden');
});

// смена временного пароля: старый пароль подтверждает, что это тот же человек
$('change-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    if ($('ch-new').value !== $('ch-repeat').value) {
        message('change-msg', 'New passwords do not match.', 'error');
        return;
    }
    const result = await api('POST', '/api/v1/auth/change-password', {
        username: $('ch-username').value,
        oldPassword: $('ch-old').value,
        newPassword: $('ch-new').value
    });
    $('ch-old').value = '';
    $('ch-new').value = '';
    $('ch-repeat').value = '';
    show('POST /api/v1/auth/change-password', result);

    if (result.status === 204) {
        $('username').value = $('ch-username').value;
        showLoginForm();
        message('login-msg', 'Password changed. Sign in with the new password.', 'ok');
    } else {
        message('change-msg', result.data ? result.data.message : 'error', 'error');
    }
});

// выход: просто выбрасываем токен. Следующий вызов API будет 401
$('logout').addEventListener('click', () => {
    accessToken = null;
    $('app-view').classList.add('hidden');
    $('user-box').classList.add('hidden');
    $('guest-view').classList.remove('hidden');
    $('approve').classList.add('hidden');
    $('result').textContent = 'Logged out. The next API call will be 401.';
    $('response-code').textContent = '—';
    $('response-code').className = 'code-pill';
});

$('create-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    const result = await api('POST', '/api/v1/vehicle-requests', {
        businessKey: $('business-key').value,
        purpose: $('purpose').value
    });
    if (result.status === 201) {
        $('request-id').value = result.data.id;
        showRequest(result.data);
    }
    show('POST /api/v1/vehicle-requests', result);
});

$('read').addEventListener('click', async () => {
    const result = await api('GET', '/api/v1/vehicle-requests/' + requestId());
    if (result.status === 200) showRequest(result.data);
    show('GET /api/v1/vehicle-requests/{id}', result);
});

$('submit').addEventListener('click', async () => {
    const result = await api('POST', '/api/v1/vehicle-requests/' + requestId() + '/submit');
    if (result.status === 200) showRequest(result.data);
    show('POST /api/v1/vehicle-requests/{id}/submit', result);
});

// закрытое действие. При 403 перечитываем заявку, чтобы показать: статус не изменился
$('approve').addEventListener('click', async () => {
    const result = await api('POST', '/api/v1/vehicle-requests/' + requestId() + '/approve');
    let note = '';
    if (result.status === 200) {
        showRequest(result.data);
    } else if (result.status === 403) {
        const current = await api('GET', '/api/v1/vehicle-requests/' + requestId());
        if (current.status === 200) {
            note = 'Request was not changed, status is still ' + current.data.status;
            showRequest(current.data);
        }
    }
    show('POST /api/v1/vehicle-requests/{id}/approve', result, note);
});
