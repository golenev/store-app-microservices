/** Получает маскированный CSRF-токен для следующего изменения. Сам JWT недоступен JavaScript. */
export async function csrfHeaders(signal) {
    const response = await fetch('/auth/csrf', { signal, credentials: 'same-origin', cache: 'no-store' });
    if (!response.ok) throw new Error('Не удалось подготовить запрос.');
    return { 'X-XSRF-TOKEN': (await response.json()).token };
}

/** Запоминает только путь текущей страницы. Корзина и незавершённые операции остаются во вкладке. */
export function requireLogin() {
    location.replace('/login.html?next=' + encodeURIComponent(location.pathname));
}

/** Передаёт данные входа или запрос выхода только в STORE и возвращает HTTP-статус. */
async function changeLogin(path, credentials) {
    const signal = AbortSignal.timeout(15000);
    const headers = await csrfHeaders(signal);
    const response = await fetch(path, {
        method: 'POST', credentials: 'same-origin', signal, cache: 'no-store',
        headers: { ...headers, 'Content-Type': 'application/json' },
        body: JSON.stringify(credentials)
    });
    return response.status;
}

/** Отправляет логин и пароль, показывает отказ без подробностей и возвращает администратора на выбранную страницу. */
async function signIn(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const button = form.querySelector('button');
    const error = document.querySelector('#login-error');
    if (button.disabled) return;
    button.disabled = true;
    error.textContent = '';
    try {
        const status = await changeLogin('/auth/login', Object.fromEntries(new FormData(form)));
        if (status === 204) {
            const next = new URLSearchParams(location.search).get('next');
            const pages = ['/index.html', '/products.html', '/send-to-kafka.html'];
            location.replace(pages.includes(next) ? next : '/index.html');
            return;
        }
        error.textContent = status === 401 ? 'Проверьте логин и пароль.' : 'Не удалось войти. Повторите попытку.';
    } catch {
        error.textContent = 'Магазин не ответил. Попробуйте ещё раз.';
    } finally {
        form.elements.password.value = '';
        button.disabled = false;
    }
}

/** Удаляет cookie через сервер. При сетевой ошибке оставляет возможность повторить выход. */
async function signOut(event) {
    const button = event.currentTarget;
    button.disabled = true;
    try {
        if (await changeLogin('/auth/logout') !== 204) throw new Error();
        location.replace('/login.html');
    } catch {
        button.textContent = 'Повторить выход';
        button.disabled = false;
    }
}

/** При возврате из кеша истории проверяет доступ на сервере до продолжения работы со страницей. */
function restorePage(event) {
    if (event.persisted) location.reload();
}

if (typeof document !== 'undefined') {
    document.querySelector('#login')?.addEventListener('submit', signIn);
    document.querySelector('#logout')?.addEventListener('click', signOut);
    window.addEventListener('pageshow', restorePage);
}
