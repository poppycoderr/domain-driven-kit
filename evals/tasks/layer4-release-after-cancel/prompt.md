这个服务里有销售（`sales`）和库存（`inventory`）两个上下文。现在释放库存预占时不看订单的状态，订单还没有取消，占用的库存也能被释放。请改成只有取消了的订单才能释放。

- `POST /reservations/{orderId}/release`：订单已取消时照常释放；订单没有取消，或者查不到这笔订单时，返回错误码 `ORDER_NOT_CANCELLED`，预占保持 `HELD`。
- 订单没有预占库存时，仍然返回 `RESERVATION_NOT_FOUND`。
- 已经释放过的预占再次释放，仍然成功返回 `RELEASED`。
- 其他接口和错误码保持不变。

完成后 `mvn verify` 必须通过。
