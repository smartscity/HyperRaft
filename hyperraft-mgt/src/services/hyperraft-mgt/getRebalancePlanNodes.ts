// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 GET /api/v1/rebalance/plans/${param0}/nodes */
export async function getRebalancePlanNodes(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.getRebalancePlanNodesParams,
  options?: { [key: string]: any }
) {
  const { planId: param0, ...queryParams } = params;
  return request<API.RebalancePlanNodePage>(
    `/api/v1/rebalance/plans/${param0}/nodes`,
    {
      method: "GET",
      params: {
        ...queryParams,
      },
      ...(options || {}),
    }
  );
}
