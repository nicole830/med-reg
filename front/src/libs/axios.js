import axios from 'axios';
import { router } from '../router/index';
import { Message } from 'view-design';
import { getAuthHeaders, refreshAccessToken, clearLoginState } from './auth';
let base = '/zwz';

/**
 * 对象转 application/x-www-form-urlencoded
 * 原来 postRequest / putRequest / postNoAuthRequest 各复制了一份，抽出来统一维护
 */
const toUrlEncoded = (data) => {
    if (!data) {
        return '';
    }
    let ret = '';
    for (let it in data) {
        ret += encodeURIComponent(it) + '=' + encodeURIComponent(data[it]) + '&';
    }
    return ret.substring(0, ret.length - 1);
};

/**
 * 统一错误提示，避免 message 为 null/undefined 时弹出空白提示
 */
const showErrorMessage = (message, fallback) => {
    Message.error(message || fallback || '未知错误');
};

/**
 * 这些接口自己就会返回 401（凭证过期/错误），不能再触发刷新，否则死循环
 */
const skipRefresh = (url) => {
    if (!url) {
        return false;
    }
    return url.indexOf('/zwz/login') > -1 || url.indexOf('/zwz/token/') > -1;
};

axios.defaults.timeout = 15000;
axios.interceptors.request.use(config => {
    return config;
}, err => {
    Message.error('请求超时');
    return Promise.resolve(err);
});

axios.interceptors.response.use(async (response) => {
    const data = response.data;

    // 文件流等非标准响应直接返回
    if (!data || typeof data !== 'object') {
        return data;
    }

    if (data.code === 401) {
        const config = response.config || {};
        // 第一次 401：先静默刷新，成功就重放一次原请求（只重放一次，避免无限循环）
        if (!skipRefresh(config.url) && !config.__isRetryRequest) {
            const refreshed = await refreshAccessToken();
            if (refreshed) {
                config.__isRetryRequest = true;
                config.headers = Object.assign({}, config.headers, getAuthHeaders());
                return axios(config);
            }
        }
        clearLoginState();
        if (router.history.current.name != "login") {
            showErrorMessage(data.message, "未知错误，请重新登录");
            router.push('/login');
        }
        return data;
    }

    switch (data.code) {
        case 403:
            showErrorMessage(data.message, "未知错误");
            break;
        case 500:
            showErrorMessage(data.message, "未知错误");
            break;
        default:
            break;
    }

    return data;
}, (err) => {
    Message.error(err.toString());
    return Promise.resolve(err);
});

export const getRequest = (url, params) => {
    return axios({
        method: 'get',
        url: `${base}${url}`,
        params: params,
        headers: getAuthHeaders()
    });
};

export const postRequest = (url, params) => {
    return axios({
        method: 'post',
        url: `${base}${url}`,
        data: params,
        transformRequest: [toUrlEncoded],
        headers: Object.assign({ 'Content-Type': 'application/x-www-form-urlencoded' }, getAuthHeaders())
    });
};

export const putRequest = (url, params) => {
    return axios({
        method: 'put',
        url: `${base}${url}`,
        data: params,
        transformRequest: [toUrlEncoded],
        headers: Object.assign({ 'Content-Type': 'application/x-www-form-urlencoded' }, getAuthHeaders())
    });
};

export const postBodyRequest = (url, params) => {
    return axios({
        method: 'post',
        url: `${base}${url}`,
        data: params,
        headers: getAuthHeaders()
    });
};

export const getNoAuthRequest = (url, params) => {
    return axios({
        method: 'get',
        url: `${base}${url}`,
        params: params
    });
};

export const postNoAuthRequest = (url, params) => {
    return axios({
        method: 'post',
        url: `${base}${url}`,
        data: params,
        transformRequest: [toUrlEncoded],
        headers: {
            'Content-Type': 'application/x-www-form-urlencoded'
        }
    });
};
