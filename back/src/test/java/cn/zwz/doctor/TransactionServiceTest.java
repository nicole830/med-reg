package cn.zwz.doctor;

import cn.zwz.basics.exception.ZwzException;
import cn.zwz.data.entity.User;
import cn.zwz.doctor.entity.Doctor;
import cn.zwz.doctor.entity.DoctorScheduling;
import cn.zwz.doctor.entity.HospitalOrder;
import cn.zwz.doctor.entity.PaymentRecord;
import cn.zwz.doctor.service.IDoctorSchedulingService;
import cn.zwz.doctor.service.IDoctorService;
import cn.zwz.doctor.service.IHospitalOrderService;
import cn.zwz.doctor.service.IPaymentRecordService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 挂号/付款/取消/放号 下沉到 Service 层后的事务与回滚集成测试。
 * 跑在独立的 med_reg_test 库上，不碰真实 med_reg 库数据。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("test")
class TransactionServiceTest {

    @Autowired
    private IHospitalOrderService orderService;

    @Autowired
    private IDoctorService doctorService;

    @Autowired
    private IDoctorSchedulingService schedulingService;

    @Autowired
    private IPaymentRecordService paymentService;

    private Doctor doctor;
    private DoctorScheduling slot;
    private User user;

    @BeforeEach
    void setUp() {
        paymentService.remove(new QueryWrapper<>());
        orderService.remove(new QueryWrapper<>());
        schedulingService.remove(new QueryWrapper<>());
        doctorService.remove(new QueryWrapper<>());

        doctor = new Doctor();
        doctor.setDoctorName("测试医生");
        doctor.setOrderMoney(new BigDecimal("50.00"));
        doctorService.save(doctor);

        slot = new DoctorScheduling();
        slot.setDoctorId(doctor.getId());
        slot.setDoctorName(doctor.getDoctorName());
        slot.setDate("2099-01-01");
        slot.setNumber("1");
        slot.setStep("0");
        slot.setOrderFlag(0);
        schedulingService.save(slot);

        user = new User();
        user.setId("U_TEST_1");
        user.setNickname("测试用户");
    }

    private HospitalOrder bookOrder() {
        return orderService.addOrder(slot.getId(), user);
    }

    @Test
    void addOrder_shouldOccupySlotAndCreateOrder() {
        HospitalOrder order = bookOrder();
        assertThat(order.getId()).isNotBlank();
        assertThat(schedulingService.getById(slot.getId()).getOrderFlag()).isEqualTo(1);
        long active = orderService.count(new QueryWrapper<HospitalOrder>()
                .eq("order_id", slot.getId()).eq("status", 0));
        assertThat(active).isEqualTo(1);
    }

    @Test
    void addOrder_shouldRejectWhenSlotAlreadyOccupied() {
        bookOrder();
        assertThatThrownBy(() -> orderService.addOrder(slot.getId(), user))
                .isInstanceOf(ZwzException.class)
                .hasMessageContaining("手慢");
    }

    @Test
    void pay_shouldMarkPaidAndCreateRecord() {
        HospitalOrder order = bookOrder();
        orderService.pay(order.getId(), user);
        assertThat(orderService.getById(order.getId()).getMoneyFlag()).isEqualTo(1);
        assertThat(paymentService.count(new QueryWrapper<PaymentRecord>()
                .eq("order_id", order.getId()))).isEqualTo(1);
    }

    @Test
    void pay_shouldRollbackMoneyFlagWhenPaymentRecordFails() {
        HospitalOrder order = bookOrder();
        // 预置一条同 order_id 的流水，制造 uk_pay_order 唯一键冲突
        PaymentRecord pre = new PaymentRecord();
        pre.setOrderId(order.getId());
        pre.setUserId(user.getId());
        pre.setUserName(user.getNickname());
        pre.setAmount(order.getMoneyData());
        pre.setStatus(0);
        pre.setPayNo("PAY-PRE");
        paymentService.save(pre);

        assertThatThrownBy(() -> orderService.pay(order.getId(), user))
                .isInstanceOf(DataIntegrityViolationException.class);

        // money_flag 应随事务回滚为 0
        assertThat(orderService.getById(order.getId()).getMoneyFlag()).isEqualTo(0);
    }

    @Test
    void cancelUnpaid_shouldCancelAndReleaseSlot() {
        HospitalOrder order = bookOrder();
        orderService.cancel(order.getId(), user);
        assertThat(orderService.getById(order.getId()).getStatus()).isEqualTo(1);
        assertThat(schedulingService.getById(slot.getId()).getOrderFlag()).isEqualTo(0);
    }

    @Test
    void cancelPaid_shouldRefundAndReleaseSlot() {
        HospitalOrder order = bookOrder();
        orderService.pay(order.getId(), user);
        orderService.cancel(order.getId(), user);

        HospitalOrder after = orderService.getById(order.getId());
        assertThat(after.getStatus()).isEqualTo(1);
        assertThat(after.getMoneyFlag()).isEqualTo(0);
        assertThat(schedulingService.getById(slot.getId()).getOrderFlag()).isEqualTo(0);

        PaymentRecord rec = paymentService.getOne(new QueryWrapper<PaymentRecord>()
                .eq("order_id", order.getId()));
        assertThat(rec.getStatus()).isEqualTo(1);
        assertThat(rec.getRefundNo()).startsWith("REF");
    }

    @Test
    void addNumberBatch_shouldInsertSequence() {
        String msg = schedulingService.addNumberBatch(doctor, "2099-02-01", 0, 5);
        assertThat(msg).contains("1 - 5");
        long count = schedulingService.count(new QueryWrapper<DoctorScheduling>()
                .eq("doctor_id", doctor.getId())
                .eq("date", "2099-02-01")
                .eq("step", "0"));
        assertThat(count).isEqualTo(5);
    }

    @Test
    void addNumberBatch_shouldContinueNumbering() {
        schedulingService.addNumberBatch(doctor, "2099-03-01", 1, 3);
        schedulingService.addNumberBatch(doctor, "2099-03-01", 1, 2);
        long count = schedulingService.count(new QueryWrapper<DoctorScheduling>()
                .eq("doctor_id", doctor.getId())
                .eq("date", "2099-03-01")
                .eq("step", "1"));
        assertThat(count).isEqualTo(5);
    }
}
