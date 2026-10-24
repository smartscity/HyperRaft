// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 GET /api/v1/rebalance/plans/${param0}/groups */
export async function getRebalancePlanGroups(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.getRebalancePlanGroupsParams,
  options?: { [key: string]: any }
) {
  const { planId: param0, ...queryParams } = params;
  return request<API.RebalancePlanGroupPage>(
    `/api/v1/rebalance/plans/${param0}/groups`,
    {
      method: "GET",
      params: {
        ...queryParams,
      },
      ...(options || {}),
    }
  );
}
