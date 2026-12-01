package cn.zwz.doctor.service;

import cn.zwz.doctor.entity.Doctor;
import cn.zwz.doctor.entity.DoctorScheduling;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * 医生排班接口
 * @author 郑为中
 */
public interface IDoctorSchedulingService extends IService<DoctorScheduling> {

    /**
     * 放号：按该医生/日期/时段已有最大号往后批量插入，返回提示文案。
     * 并发下由数据库唯一索引 uk_doc_date_step_num 兜底，冲突抛 ZwzException。
     */
    String addNumberBatch(Doctor doctor, String date, int step, int number);
}
