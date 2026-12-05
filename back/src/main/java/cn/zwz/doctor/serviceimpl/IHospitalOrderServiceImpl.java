package cn.zwz.doctor.serviceimpl;

import cn.hutool.core.date.DateUtil;
import cn.hutool.core.util.IdUtil;
import cn.zwz.basics.exception.ZwzException;
import cn.zwz.data.entity.User;
import cn.zwz.data.utils.ZwzNullUtils;
import cn.zwz.doctor.entity.Doctor;
import cn.zwz.doctor.entity.DoctorScheduling;
import cn.zwz.doctor.entity.HospitalOrder;
import cn.zwz.doctor.entity.PaymentRecord;
import cn.zwz.doctor.mapper.HospitalOrderMapper;
import cn.zwz.doctor.service.IDoctorSchedulingService;
import cn.zwz.doctor.service.IDoctorService;
import cn.zwz.doctor.service.IHospitalOrderService;
import cn.zwz.doctor.service.IPaymentRecordService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Date;
import java.util.Objects;

/**
 * 挂号接口实现
 * @author 郑为中
 */
@Service
public class IHospitalOrderServiceImpl extends ServiceImpl<HospitalOrderMapper, HospitalOrder> implements IHospitalOrderService {

    @Autowired
    private IDoctorService iDoctorService;

    @Autowired
    private IDoctorSchedulingService iDoctorSchedulingService;

    @Autowired
    private IPaymentRecordService iPaymentRecordService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public HospitalOrder addOrder(String slotId, User user) {
        DoctorScheduling ds = iDoctorSchedulingService.getById(slotId);
        if (ds == null) {
            throw new ZwzException("号源不存在");
        }
        if (ds.getOrderFlag() > 0) {
            throw new ZwzException("您手慢拉,该号已被别人预约!");
        }
        // 过期号源不能挂
        if (ZwzNullUtils.isNull(ds.getDate()) || ds.getDate().compareTo(DateUtil.today()) < 0) {
            throw new ZwzException("该号源已过期，请选择今日或之后的号源");
        }
        Doctor doctor = iDoctorService.getById(ds.getDoctorId());
        if (doctor == null) {
            throw new ZwzException("医生不存在");
        }
        // 原子占号：数据库行锁保证并发下只有一个请求能把 0 改成 1
        boolean occupied = iDoctorSchedulingService.update(new UpdateWrapper<DoctorScheduling>()
                .eq("id", ds.getId())
                .eq("order_flag", 0)
                .set("order_flag", 1));
        if (!occupied) {
            throw new ZwzException("您手慢拉,该号已被别人预约!");
        }
        HospitalOrder ho = new HospitalOrder();
        ho.setUserId(user.getId());
        ho.setUserName(user.getNickname());
        ho.setOrderId(ds.getId());
        ho.setNumber(ds.getNumber());
        ho.setStep(ds.getStep());
        ho.setDateTime(ds.getDate());
        ho.setDoctorId(ds.getDoctorId());
        ho.setDoctorName(ds.getDoctorName());
        ho.setMoneyData(doctor.getOrderMoney());
        if (!saveOrUpdate(ho)) {
            // 抛异常触发事务回滚，把刚占的号源一起回退
            throw new ZwzException("挂号单创建失败");
        }
        return ho;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void pay(String orderId, User user) {
        HospitalOrder ho = getById(orderId);
        if (ho == null) {
            throw new ZwzException("挂号单不存在");
        }
        // 只能给自己付款，防止 IDOR
        if (!Objects.equals(ho.getUserId(), user.getId())) {
            throw new ZwzException("无权操作该挂号单");
        }
        if (ho.getStatus() != 0) {
            throw new ZwzException("该挂号单已取消，不能付款");
        }
        // 条件更新：并发的重复付款只有一次能成功
        boolean paid = update(new UpdateWrapper<HospitalOrder>()
                .eq("id", orderId)
                .eq("status", 0)
                .eq("money_flag", 0)
                .set("money_flag", 1));
        if (!paid) {
            throw new ZwzException("该挂号单已支付或已取消，请勿重复付款");
        }
        // 付款成功写支付流水；流水写失败会抛异常，事务把 money_flag 一并回滚
        createPaymentRecord(ho);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancel(String orderId, User user) {
        // 锁住订单行，避免“付款”和“取消”并发时漏写退款流水
        //证据在 `.eq("id", orderId)`：它按 `id` 字段查，而 `id` 是 `HospitalOrder` 继承自 `ZwzBaseEntity` 的**主键**，也就是这张挂号单的 "订单号"。
        //
        //`pay()` 里同理：`getById(orderId)` 也说明参数传的是主键 id。
        HospitalOrder ho = getOne(new QueryWrapper<HospitalOrder>()
                .eq("id", orderId).last("FOR UPDATE"));
        if (ho == null) {
            throw new ZwzException("挂号单不存在");
        }
        if (!Objects.equals(ho.getUserId(), user.getId())) {
            throw new ZwzException("无权操作该挂号单");
        }
        if (ho.getStatus() != 0) {
            throw new ZwzException("该挂号单已取消，请勿重复操作");
        }
        // 条件更新：同一张单并发取消只有一次生效
        boolean cancelled = update(new UpdateWrapper<HospitalOrder>()
                .eq("id", orderId)
                .eq("status", 0)
                .set("status", 1)
                .set("money_flag", 0));
        if (!cancelled) {
            throw new ZwzException("该挂号单已取消，请勿重复操作");
        }
        // 已付款订单取消时补退款流水（行锁保证这里读到的是取消前的最新付款状态）
        if (ho.getMoneyFlag() == 1) {
            refundPayment(ho);
        }
        // 取消后必须把号源放回可预约状态，否则号源被永久占用
        releaseSlot(ho.getOrderId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteByIds(String[] ids) {
        for (String id : ids) {
            HospitalOrder ho = getOne(new QueryWrapper<HospitalOrder>()
                    .eq("id", id).last("FOR UPDATE"));
            if (ho == null) {
                continue;
            }
            // 删除已付款订单前补退款流水，避免“删单不退钱”
            if (ho.getMoneyFlag() == 1) {
                refundPayment(ho);
            }
            if (!removeById(id)) {
                throw new ZwzException("挂号单删除失败");
            }
            // 只释放“仍有效”订单占用的号源；已取消单在取消时已经释放过，再释放会误伤别人的号
            if (ho.getStatus() == 0) {
                releaseSlot(ho.getOrderId());
            }
        }
    }

    /**
     * 释放号源：只有当前是“已预约”才回退，避免把别人刚抢到的号放掉
     */
    private void releaseSlot(String slotId) {
        if (ZwzNullUtils.isNull(slotId)) {
            return;
        }
        DoctorScheduling ds = iDoctorSchedulingService.getById(slotId);
        if (ds == null) {
            return;
        }
        // 号源上还挂着别的有效单时不能放号，否则会把别人刚预约的号放回池子
        long activeOrders = count(new QueryWrapper<HospitalOrder>()
                .eq("order_id", slotId)
                .eq("status", 0));
        if (activeOrders > 0) {
            return;
        }
        iDoctorSchedulingService.update(new UpdateWrapper<DoctorScheduling>()
                .eq("id", slotId)
                .eq("order_flag", 1)
                .set("order_flag", 0));
    }

    /**
     * 写支付流水：一张挂号单只允许一条流水，order_id 上有唯一索引
     */
    private void createPaymentRecord(HospitalOrder ho) {
        PaymentRecord record = new PaymentRecord();
        record.setOrderId(ho.getId());
        record.setUserId(ho.getUserId());
        record.setUserName(ho.getUserName());
        record.setAmount(ho.getMoneyData() == null ? BigDecimal.ZERO : ho.getMoneyData());
        record.setStatus(0);
        record.setPayNo("PAY" + IdUtil.getSnowflake(1, 1).nextId());
        record.setRemark("挂号支付");
        if (!iPaymentRecordService.save(record)) {
            throw new ZwzException("支付流水写入失败");
        }
    }

    /**
     * 写退款流水：已有支付流水就把原流水置为已退款；历史订单没有流水则补一条退款记录
     */
    private void refundPayment(HospitalOrder ho) {
        PaymentRecord record = iPaymentRecordService.getOne(new QueryWrapper<PaymentRecord>()
                .eq("order_id", ho.getId()));
        String refundNo = "REF" + IdUtil.getSnowflake(1, 1).nextId();
        if (record == null) {
            PaymentRecord refund = new PaymentRecord();
            refund.setOrderId(ho.getId());
            refund.setUserId(ho.getUserId());
            refund.setUserName(ho.getUserName());
            refund.setAmount(ho.getMoneyData() == null ? BigDecimal.ZERO : ho.getMoneyData());
            refund.setStatus(1);
            refund.setRefundNo(refundNo);
            refund.setRemark("历史订单退款（无支付流水）");
            if (!iPaymentRecordService.save(refund)) {
                throw new ZwzException("退款流水写入失败");
            }
            return;
        }
        if (record.getStatus() != null && record.getStatus() == 1) {
            return;
        }
        boolean refunded = iPaymentRecordService.update(new UpdateWrapper<PaymentRecord>()
                .eq("id", record.getId())
                .eq("status", 0)
                .set("status", 1)
                .set("refund_no", refundNo)
                .set("update_time", new Date())
                .set("remark", "取消挂号退款"));
        if (!refunded) {
            throw new ZwzException("退款流水更新失败");
        }
    }
}
