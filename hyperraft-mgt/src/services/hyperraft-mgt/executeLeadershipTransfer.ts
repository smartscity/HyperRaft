// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 POST /api/v1/operations/${param0}/execute-transfer */
export async function executeLeadershipTransfer(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.executeLeadershipTransferParams,
  body: Record<string, any>,
  options?: { [key: string]: any }
) {
  const { operationId: param0, ...queryParams } = params;
  return request<any>(`/api/v1/operations/${param0}/execute-transfer`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    params: { ...queryParams },
    data: body,
    ...(options || {}),
  });
}
