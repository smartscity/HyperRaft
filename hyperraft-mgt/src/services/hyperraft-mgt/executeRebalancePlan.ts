// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 POST /api/v1/rebalance/plans/${param0}/execute */
export async function executeRebalancePlan(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.executeRebalancePlanParams,
  body: API.RebalanceExecute,
  options?: { [key: string]: any }
) {
  const { planId: param0, ...queryParams } = params;
  return request<API.Operation>(`/api/v1/rebalance/plans/${param0}/execute`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    params: { ...queryParams },
    data: body,
    ...(options || {}),
  });
}
