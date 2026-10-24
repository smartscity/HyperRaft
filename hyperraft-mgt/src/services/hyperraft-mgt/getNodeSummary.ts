// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 GET /api/v1/inventory/nodes/${param0} */
export async function getNodeSummary(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.getNodeSummaryParams,
  options?: { [key: string]: any }
) {
  const { nodeId: param0, ...queryParams } = params;
  return request<API.NodeSummaryDetail>(`/api/v1/inventory/nodes/${param0}`, {
    method: "GET",
    params: { ...queryParams },
    ...(options || {}),
  });
}
