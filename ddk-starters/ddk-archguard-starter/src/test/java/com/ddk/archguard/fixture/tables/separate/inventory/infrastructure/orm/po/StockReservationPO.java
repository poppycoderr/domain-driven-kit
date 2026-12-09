package com.ddk.archguard.fixture.tables.separate.inventory.infrastructure.orm.po;

import com.baomidou.mybatisplus.annotation.TableName;

@TableName("t_stock_reservation")
public class StockReservationPO {

    private Long id;

    /** 只保存订单的 ID，不映射订单的表 */
    private Long orderId;
}
