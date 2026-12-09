package com.acme.order.infrastructure.orm.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

/**
 * 会员表的持久化对象。
 */
@Data
@TableName("t_member")
public class MemberPO {

    @TableId(type = IdType.INPUT)
    private Long id;

    private Long points;

    @Version
    private Long version;
}
