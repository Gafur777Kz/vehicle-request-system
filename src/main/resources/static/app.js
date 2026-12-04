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
        data = null; // пустое тело
    }
    return { status: response.status, data: data };
}

// показываем статус и статус заявки, а при ошибке - code, message, correlationId
function show(title, result, note) {
    const box = $('result');
    const lines = [title, 'HTTP ' + result.status];
    const d = result.data || {};
    if (result.status < 400) {
        if (d.businessKey) lines.push('Request: ' + d.businessKey + '  id: ' + d.id);
        if (d.status) {
            lines.push('Status: ' + d.status);
            showRoute(d.status);
        }
        box.className = 'result ok';
    } else {
        lines.push('code: ' + d.code);
        lines.push('message: ' + d.message);
        lines.push('correlationId: ' + d.correlationId);
        box.className = 'result error';
    }
    if (note) lines.push(note);
    box.textContent = lines.join('\n');
}

// подсвечиваем маршрут DRAFT -> SUBMITTED -> APPROVED по статусу заявки
const ORDER = ['DRAFT', 'SUBMITTED', 'APPROVED'];

function showRoute(status) {
    const reached = ORDER.indexOf(status);
    document.querySelectorAll('#route li').forEach((li, i) => {
        li.classList.toggle('done', reached >= 0 && i <= reached);
    });
}

function requestId() {
    return $('request-id').value.trim();
}

// вход: POST /api/v1/auth/login, потом GET /api/me чтобы показать имя и роль
$('login-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    const login = await api('POST', '/api/v1/auth/login', {
        username: $('username').value,
        password: $('password').value
    });
    $('password').value = '';
    if (login.status !== 200) {
        show('POST /api/v1/auth/login', login);
        return;
    }
    accessToken = login.data.accessToken;
    const me = await api('GET', '/api/me');
    $('me-name').textContent = me.data.username;
    $('me-role').textContent = me.data.authorities.map((a) => a.replace('ROLE_', '')).join(', ');
    $('me-expires').textContent = (login.data.expiresIn / 60) + ' minutes';
    $('login-card').classList.add('hidden');
    $('session-card').classList.remove('hidden');
    show('POST /api/v1/auth/login', { status: 200, data: {} }, 'Logged in as ' + me.data.username);
});

// выход: просто выбрасываем токен. Следующий вызов API будет 401
$('logout').addEventListener('click', () => {
    accessToken = null;
    $('session-card').classList.add('hidden');
    $('login-card').classList.remove('hidden');
    $('result').className = 'result';
    $('result').textContent = 'Logged out. The next API call should be 401.';
});

$('create-form').addEventListener('submit', async (event) => {
    event.preventDefault();
    const result = await api('POST', '/api/v1/vehicle-requests', {
        businessKey: $('business-key').value,
        purpose: $('purpose').value
    });
    if (result.status === 201) {
        $('request-id').value = result.data.id;
    }
    show('POST /api/v1/vehicle-requests', result);
});

$('read').addEventListener('click', async () => {
    const result = await api('GET', '/api/v1/vehicle-requests/' + requestId());
    show('GET /api/v1/vehicle-requests/{id}', result);
});

$('submit').addEventListener('click', async () => {
    const result = await api('POST', '/api/v1/vehicle-requests/' + requestId() + '/submit');
    show('POST /api/v1/vehicle-requests/{id}/submit', result);
});

// закрытое действие. При 403 перечитываем заявку, чтобы показать: статус не изменился
$('approve').addEventListener('click', async () => {
    const result = await api('POST', '/api/v1/vehicle-requests/' + requestId() + '/approve');
    let note = '';
    if (result.status === 403) {
        const current = await api('GET', '/api/v1/vehicle-requests/' + requestId());
        if (current.status === 200) {
            note = 'Request was not changed, status is still ' + current.data.status;
            showRoute(current.data.status);
        }
    }
    show('POST /api/v1/vehicle-requests/{id}/approve', result, note);
});

// ---------- автопарк: карточки машин на главной странице ----------
// это только витрина: машину назначает диспетчер, в API машин нет

const FLEET = [
    { model: 'Chevrolet Cobalt', kind: 'sedan', tag: 'Economy', plate: '214 ABV 02', color: '#d9dde3',
      seats: 5, gearbox: 'Automatic', fuel: 'Petrol 1.5', trunk: '545 L',
      text: 'Short trips around the city: bank, tax office, meetings with partners.' },
    { model: 'Hyundai Elantra', kind: 'sedan', tag: 'Comfort', plate: '381 KRT 02', color: '#2f5d9b',
      seats: 5, gearbox: 'Automatic', fuel: 'Petrol 2.0', trunk: '474 L',
      text: 'Day trips in the city and to the airport with a small suitcase.' },
    { model: 'Toyota Camry', kind: 'sedan', tag: 'Business', plate: '707 VRS 02', color: '#1d1d1f',
      seats: 5, gearbox: 'Automatic', fuel: 'Petrol 2.5', trunk: '493 L',
      text: 'Meetings with guests and management, airport pick-ups.' },
    { model: 'Toyota Land Cruiser Prado', kind: 'suv', tag: '4x4', plate: '550 PRD 02', color: '#ffffff',
      seats: 7, gearbox: 'Automatic', fuel: 'Petrol 2.7', trunk: '620 L',
      text: 'Trips to the regions and mountain roads, works in winter.' },
    { model: 'Hyundai Staria', kind: 'van', tag: 'Minivan', plate: '908 STR 02', color: '#c8102e',
      seats: 9, gearbox: 'Automatic', fuel: 'Diesel 2.2', trunk: '831 L',
      text: 'A team of up to eight people: conferences, events, site visits.' },
    { model: 'Ford Transit', kind: 'van', tag: 'Shuttle', plate: '115 TRN 02', color: '#e9ecef',
      seats: 5, gearbox: 'Manual', fuel: 'Diesel 2.2', trunk: 'Cargo 10 m³',
      text: 'Moving equipment, furniture and boxes between offices.' }
];

// рисуем машину сбоку на SVG: седан, внедорожник или микроавтобус
function carSvg(kind, color) {
    const glass = '#cfe0f1';
    const shapes = {
        sedan: {
            body: 'M14 76 Q14 61 34 58 L70 53 Q92 30 117 28 L160 28 Q182 30 200 53 L222 58 Q234 61 234 76 L234 84 L14 84 Z',
            windows: ['M84 53 Q100 35 118 34 L136 34 L136 53 Z', 'M143 34 L159 34 Q176 36 190 53 L143 53 Z'],
            wheels: [60, 192], y: 84
        },
        suv: {
            body: 'M14 80 L14 60 Q16 51 30 49 L58 47 L76 22 Q80 17 92 17 L182 17 Q194 17 200 25 L216 47 Q230 49 232 60 L232 86 L14 86 Z',
            windows: ['M84 25 L128 25 L128 47 L68 47 Z', 'M135 25 L178 25 Q187 25 191 31 L204 47 L135 47 Z'],
            wheels: [60, 190], y: 86
        },
        van: {
            body: 'M12 86 L12 30 Q12 15 28 15 L172 15 Q188 15 198 29 L222 54 Q234 58 234 69 L234 88 L12 88 Z',
            windows: ['M24 25 L70 25 L70 48 L24 48 Z', 'M78 25 L124 25 L124 48 L78 48 Z', 'M132 25 L170 25 Q180 25 188 33 L206 50 L132 50 Z'],
            wheels: [56, 196], y: 88
        }
    };
    const s = shapes[kind];
    const windows = s.windows.map((d) => `<path d="${d}" fill="${glass}"/>`).join('');
    const wheels = s.wheels.map((x) =>
        `<circle cx="${x}" cy="${s.y}" r="17" fill="#222"/><circle cx="${x}" cy="${s.y}" r="8" fill="#b9bec5"/>`).join('');
    return `<svg viewBox="0 0 248 112" role="img" aria-label="${kind}">
        <ellipse cx="124" cy="${s.y + 15}" rx="112" ry="6" fill="#000" opacity=".08"/>
        <path d="${s.body}" fill="${color}" stroke="#1d1d1f" stroke-opacity=".25" stroke-width="1.5"/>
        ${windows}
        <rect x="${kind === 'van' ? 224 : 222}" y="${s.y - 20}" width="10" height="6" rx="2" fill="#ffd166"/>
        <rect x="14" y="${s.y - 20}" width="8" height="6" rx="2" fill="#c8102e"/>
        ${wheels}
    </svg>`;
}

function showFleet(kind) {
    const cars = FLEET.filter((car) => kind === 'all' || car.kind === kind);
    $('fleet-list').innerHTML = cars.map((car, i) => `
        <article class="car">
            <div class="car-photo"><span class="tag">${car.tag}</span>${carSvg(car.kind, car.color)}</div>
            <div class="car-body">
                <h3>${car.model}</h3>
                <span class="plate">${car.plate}</span>
                <ul class="specs">
                    <li>Seats: <b>${car.seats}</b></li>
                    <li>Gearbox: <b>${car.gearbox}</b></li>
                    <li>Engine: <b>${car.fuel}</b></li>
                    <li>Trunk: <b>${car.trunk}</b></li>
                </ul>
                <p>${car.text}</p>
                <button class="btn btn-light wide" data-model="${car.model}">Request this car</button>
            </div>
        </article>`).join('');
}

// вкладки All / Sedans / SUVs / Vans
document.querySelectorAll('#fleet-tabs .tab').forEach((tab) => {
    tab.addEventListener('click', () => {
        document.querySelectorAll('#fleet-tabs .tab').forEach((t) => t.classList.remove('active'));
        tab.classList.add('active');
        showFleet(tab.dataset.kind);
    });
});

// "Request this car": подставляем модель в цель поездки и прокручиваем к порталу
$('fleet-list').addEventListener('click', (event) => {
    const model = event.target.dataset.model;
    if (!model) {
        return;
    }
    $('purpose').value = model + ': ';
    $('picked-car').textContent = 'Chosen car: ' + model + '. Write where and when you need it.';
    $('portal').scrollIntoView();
    $('purpose').focus();
});

$('hero-car').innerHTML = carSvg('sedan', '#c8102e');
$('stat-cars').textContent = FLEET.length;
$('stat-seats').textContent = FLEET.reduce((sum, car) => sum + car.seats, 0);
showFleet('all');
