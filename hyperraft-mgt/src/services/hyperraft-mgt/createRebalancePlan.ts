// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 POST /api/v1/rebalance/plans */
export async function createRebalancePlan(
  body: API.RebalanceCreate,
  options?: { [key: string]: any }
) {
  return request<API.RebalancePlan>("/api/v1/rebalance/plans", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    data: body,
    ...(options || {}),
  });
}
