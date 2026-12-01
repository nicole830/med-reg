package cn.zwz.doctor.controller;

import cn.zwz.basics.baseVo.PageVo;
import cn.zwz.basics.baseVo.Result;
import cn.zwz.basics.utils.PageUtil;
import cn.zwz.basics.utils.ResultUtil;
import cn.zwz.basics.utils.SecurityUtil;
import cn.zwz.data.entity.User;
import cn.zwz.data.utils.ZwzNullUtils;
import cn.zwz.doctor.entity.HospitalOrder;
import cn.zwz.doctor.service.IHospitalOrderService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import io.swagger.annotations.Api;
import io.swagger.annotations.ApiOperation;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Objects;

/**
 * @author 郑为中
 */
@RestController
@Api(tags = "挂号管理接口")
@RequestMapping("/zwz/hospitalOrder")
public class HospitalOrderController {

    @Autowired
    private IHospitalOrderService iHospitalOrderService;

    @Autowired
    private SecurityUtil securityUtil;

    @RequestMapping(value = "/getMyOrderList", method = RequestMethod.POST)
    @ApiOperation(value = "查询我的挂号")
    public Result<IPage<HospitalOrder>> getMyOrderList(@ModelAttribute HospitalOrder order, @ModelAttribute PageVo page){
        User currUser = securityUtil.getCurrUser();
        QueryWrapper<HospitalOrder> qw = new QueryWrapper<>();
        qw.eq("user_id",currUser.getId());
        qw.orderByDesc("create_time");
        if(!ZwzNullUtils.isNull(order.getDateTime())) {
            qw.eq("date_time",order.getDateTime());
        }
        if(!ZwzNullUtils.isNull(order.getDoctorName())) {
            qw.like("doctor_name",order.getDoctorName());
        }
        return new ResultUtil<IPage<HospitalOrder>>().setData(iHospitalOrderService.page(PageUtil.initMpPage(page),qw));
    }

    @RequestMapping(value = "/getOrderPage", method = RequestMethod.GET)
    @ApiOperation(value = "查询全部挂号记录（仅管理员）")
    public Result<IPage<HospitalOrder>> getOrderPage(@ModelAttribute PageVo page,
                                                     @RequestParam(required = false) String dateTime,
                                                     @RequestParam(required = false) String doctorName,
                                                     @RequestParam(required = false) String userName,
                                                     @RequestParam(required = false) Integer status,
                                                     @RequestParam(required = false) Integer moneyFlag){
        User currUser = securityUtil.getCurrUser();
        boolean isAdmin = currUser.getRoles() != null
                && currUser.getRoles().stream().anyMatch(r -> Objects.equals("ROLE_ADMIN", r.getName()));
        if(!isAdmin) {
            return ResultUtil.<IPage<HospitalOrder>>error("仅管理员可查看全部挂号记录");
        }
        QueryWrapper<HospitalOrder> qw = new QueryWrapper<>();
        if(!ZwzNullUtils.isNull(dateTime)) {
            qw.eq("date_time",dateTime);
        }
        if(!ZwzNullUtils.isNull(doctorName)) {
            qw.like("doctor_name",doctorName);
        }
        if(!ZwzNullUtils.isNull(userName)) {
            qw.like("user_name",userName);
        }
        if(status != null) {
            qw.eq("status",status);
        }
        if(moneyFlag != null) {
            qw.eq("money_flag",moneyFlag);
        }
        qw.orderByDesc("create_time");
        return new ResultUtil<IPage<HospitalOrder>>().setData(iHospitalOrderService.page(PageUtil.initMpPage(page),qw));
    }

    @RequestMapping(value = "/payMoney", method = RequestMethod.POST)
    @ApiOperation(value = "挂号付款")
    public Result<Object> payMoney(@RequestParam String orderId){
        iHospitalOrderService.pay(orderId, securityUtil.getCurrUser());
        return ResultUtil.success("付款成功");
    }

    @RequestMapping(value = "/noneOrder", method = RequestMethod.POST)
    @ApiOperation(value = "取消挂号")
    public Result<Object> noneOrder(@RequestParam String orderId){
        iHospitalOrderService.cancel(orderId, securityUtil.getCurrUser());
        return ResultUtil.success("取消成功");
    }

    @RequestMapping(value = "/addOrder", method = RequestMethod.POST)
    @ApiOperation(value = "新增挂号")
    public Result<Object> addOrder(@RequestParam String orderId){
        iHospitalOrderService.addOrder(orderId, securityUtil.getCurrUser());
        return ResultUtil.success("预约成功!");
    }

    @RequestMapping(value = "/getAll", method = RequestMethod.GET)
    @ApiOperation(value = "查询所有挂号信息")
    public Result<List<HospitalOrder>> getAll(){
        return new ResultUtil<List<HospitalOrder>>().setData(iHospitalOrderService.list());
    }

    @RequestMapping(value = "/getByPage", method = RequestMethod.GET)
    @ApiOperation(value = "查询挂号信息")
    public Result<IPage<HospitalOrder>> getByPage(PageVo page){
        return new ResultUtil<IPage<HospitalOrder>>().setData(iHospitalOrderService.page(PageUtil.initMpPage(page)));
    }

    @RequestMapping(value = "/insertOrUpdate", method = RequestMethod.POST)
    @ApiOperation(value = "增改挂号信息")
    public Result<HospitalOrder> saveOrUpdate(HospitalOrder hospitalOrder){
        if(iHospitalOrderService.saveOrUpdate(hospitalOrder)){
            return new ResultUtil<HospitalOrder>().setData(hospitalOrder);
        }
        return ResultUtil.error();
    }

    @RequestMapping(value = "/delByIds", method = RequestMethod.POST)
    @ApiOperation(value = "删除挂号信息")
    public Result<Object> delAllByIds(@RequestParam String[] ids){
        iHospitalOrderService.deleteByIds(ids);
        return ResultUtil.success();
    }
}
