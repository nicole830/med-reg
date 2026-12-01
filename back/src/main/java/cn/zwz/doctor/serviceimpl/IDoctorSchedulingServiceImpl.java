package cn.zwz.doctor.serviceimpl;

import cn.zwz.basics.exception.ZwzException;
import cn.zwz.data.utils.ZwzNullUtils;
import cn.zwz.doctor.entity.Doctor;
import cn.zwz.doctor.entity.DoctorScheduling;
import cn.zwz.doctor.mapper.DoctorSchedulingMapper;
import cn.zwz.doctor.service.IDoctorSchedulingService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * 医生排班接口实现
 * @author 郑为中
 */
@Service
public class IDoctorSchedulingServiceImpl extends ServiceImpl<DoctorSchedulingMapper, DoctorScheduling> implements IDoctorSchedulingService {

    @Override
    @Transactional(rollbackFor = Exception.class)
    public String addNumberBatch(Doctor doctor, String date, int step, int number) {
        // 幂等：接着该医生/日期/时段已有最大号往后放，重复点击不会生成重复号
        QueryWrapper<DoctorScheduling> maxQw = new QueryWrapper<>();
        maxQw.select("COALESCE(MAX(CAST(number AS UNSIGNED)), 0) AS number");
        maxQw.eq("doctor_id", doctor.getId());
        maxQw.eq("date", date);
        maxQw.eq("step", String.valueOf(step));
        DoctorScheduling maxRow = getOne(maxQw);
        int start = 1;
        if (maxRow != null && !ZwzNullUtils.isNull(maxRow.getNumber())) {
            try {
                start = Integer.parseInt(maxRow.getNumber()) + 1;
            } catch (NumberFormatException e) {
                throw new ZwzException("已有号源编号异常，无法继续放号");
            }
        }
        List<DoctorScheduling> batch = new ArrayList<>();
        for (int i = 0; i < number; i++) {
            DoctorScheduling ds = new DoctorScheduling();
            ds.setDoctorId(doctor.getId());
            ds.setDoctorName(doctor.getDoctorName());
            ds.setNumber((start + i) + "");
            ds.setStep(step + "");
            ds.setDate(date);
            ds.setOrderFlag(0);
            batch.add(ds);
        }
        // 批量插入，避免 for 循环一条一条写库
        try {
            saveBatch(batch);
        } catch (DataIntegrityViolationException e) {
            // 并发下两个请求算出了同一段号：唯一索引拦下后给出放号场景专属提示（DuplicateKeyException 是它的子类）
            throw new ZwzException("该医生该时段号源正在被放号，请稍后重试");
        } catch (RuntimeException e) {
            throw e;
        }
        return "放号成功，本次号源 " + start + " - " + (start + number - 1);
    }
}
