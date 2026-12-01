import axios from 'axios';
import Cookies from 'js-cookie';
import { getStore, setStore, removeStore } from './storage';

/**
 * 登录态工具
 *
 * 约定：
 *   access  —— JWT，短时效，放 localStorage（拦截器统一注入 header）
 *   refresh —— 长期凭证，由服务端写入 httpOnly Cookie，前端读不到、也偷不走
 * 刷新采用单飞：同一时刻只允许一个 /token/refresh 在飞，其余请求等它的结果。
 */

const BASE = '/zwz';
const REFRESH_HEADER = 'refreshToken';

// 独立实例：不挂全局拦截器，避免刷新请求自己触发"再刷新"导致死循环
const raw = axios.create({ timeout: 15000 });

let refreshingPromise = null;

export function getAccessToken() {
    return getStore('accessToken') || '';
}

export function getAuthHeaders() {
    return { accessToken: getAccessToken() };
}

/**
 * 兼容两种返回：老接口给字符串，新接口给 { accessToken, refreshToken, expiresIn }
 */
export function saveLoginResult(result) {
    if (!result) {
        return;
    }
    if (typeof result === 'string') {
        setStore('accessToken', result);
        return;
    }
    setStore('accessToken', result.accessToken || '');
    // refresh 由服务端写进 httpOnly Cookie，前端不落盘：
    // 一旦存进 localStorage，XSS 就能读走，httpOnly 就白设了。
    // 只有非浏览器客户端（脚本/移动端）才需要从 header 传 refresh。
    if (result.expiresIn) {
        setStore('tokenExpireAt', Date.now() + Number(result.expiresIn) * 1000);
    }
}

export function clearLoginState() {
    removeStore('accessToken');
    removeStore('refreshToken');
    removeStore('tokenExpireAt');
    Cookies.remove('userInfo');
}

/**
 * 用 refresh 换新 access。成功返回 true。
 * withCredentials 让浏览器把 httpOnly cookie 带上；非浏览器环境则退回 header 里的 refresh。
 */
export function refreshAccessToken() {
    if (refreshingPromise) {
        return refreshingPromise;
    }
    const headerRefresh = getStore('refreshToken') || '';
    refreshingPromise = raw({
        method: 'post',
        url: BASE + '/token/refresh',
        withCredentials: true,
        headers: headerRefresh ? { [REFRESH_HEADER]: headerRefresh } : {}
    }).then(res => {
        const data = res.data || {};
        if (data.success && data.result && data.result.accessToken) {
            saveLoginResult(data.result);
            return true;
        }
        return false;
    }).catch(() => false).then(ok => {
        refreshingPromise = null;
        return ok;
    });
    return refreshingPromise;
}

/**
 * 上传等"绕过 axios 拦截器"的请求，发出去之前先确保 token 还没过期（提前 60 秒）
 */
export function ensureTokenFresh() {
    const expireAt = Number(getStore('tokenExpireAt') || 0);
    if (expireAt && Date.now() > expireAt - 60 * 1000) {
        return refreshAccessToken();
    }
    return Promise.resolve(true);
}

export function logout() {
    const headerRefresh = getStore('refreshToken') || '';
    return raw({
        method: 'post',
        url: BASE + '/token/logout',
        withCredentials: true,
        headers: headerRefresh ? { [REFRESH_HEADER]: headerRefresh } : {}
    }).catch(() => null).then(() => {
        clearLoginState();
    });
}
