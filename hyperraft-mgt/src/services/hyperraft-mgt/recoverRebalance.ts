// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 POST /api/v1/operations/${param0}/rebalance-recovery */
export async function recoverRebalance(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.recoverRebalanceParams,
  body: API.RebalanceRecoveryRequest,
  options?: { [key: string]: any }
) {
  const { operationId: param0, ...queryParams } = params;
  return request<any>(`/api/v1/operations/${param0}/rebalance-recovery`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    params: { ...queryParams },
    data: body,
    ...(options || {}),
  });
}
