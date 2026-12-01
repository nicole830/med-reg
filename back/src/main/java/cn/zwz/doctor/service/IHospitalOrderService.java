package cn.zwz.doctor.service;

import cn.zwz.data.entity.User;
import cn.zwz.doctor.entity.HospitalOrder;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * 挂号接口
 * @author 郑为中
 */
public interface IHospitalOrderService extends IService<HospitalOrder> {

    /**
     * 挂号：原子占号 + 写挂号单，任一步失败整体回滚。
     * 业务失败（号源不存在 / 已被占 / 已过期 / 医生不存在等）抛 ZwzException。
     */
    HospitalOrder addOrder(String slotId, User user);

    /**
     * 付款：条件更新防重复付款 + 写支付流水，流水写失败回滚付款状态。
     */
    void pay(String orderId, User user);

    /**
     * 取消挂号：条件更新 + 已付款补退款流水 + 释放号源。
     */
    void cancel(String orderId, User user);

    /**
     * 删除挂号单（管理员）：删单 + 已付款补退款 + 释放仍有效订单占用的号源。
     */
    void deleteByIds(String[] ids);
}
