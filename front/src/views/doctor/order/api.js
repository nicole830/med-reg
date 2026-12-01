import { getRequest } from '@/libs/axios';

// 查询全部挂号记录（仅管理员）
export const getOrderPage = (params) => {
    return getRequest('/hospitalOrder/getOrderPage', params)
}
