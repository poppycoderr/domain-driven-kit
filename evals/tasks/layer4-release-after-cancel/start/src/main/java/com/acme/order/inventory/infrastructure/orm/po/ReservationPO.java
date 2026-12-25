package com.acme.order.inventory.infrastructure.orm.po;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import lombok.Data;

/**
 * 预占表的持久化对象。
 */
@Data
@TableName("t_reservation")
public class ReservationPO {

    @TableId(type = IdType.INPUT)
    private Long orderId;

    private String sku;

    private Integer quantity;

    private String status;

    @Version
    private Long version;
}
