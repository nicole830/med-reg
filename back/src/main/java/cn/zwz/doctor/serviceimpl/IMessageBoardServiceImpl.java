package cn.zwz.doctor.serviceimpl;

import cn.zwz.doctor.mapper.MessageBoardMapper;
import cn.zwz.doctor.entity.MessageBoard;
import cn.zwz.doctor.service.IMessageBoardService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * 留言板接口实现
 * @author 郑为中
 */
@Service
public class IMessageBoardServiceImpl extends ServiceImpl<MessageBoardMapper, MessageBoard> implements IMessageBoardService {

}