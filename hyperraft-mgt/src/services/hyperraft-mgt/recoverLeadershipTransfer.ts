// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 POST /api/v1/operations/${param0}/leadership-recovery */
export async function recoverLeadershipTransfer(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.recoverLeadershipTransferParams,
  body: API.TransferRecoveryRequest,
  options?: { [key: string]: any }
) {
  const { operationId: param0, ...queryParams } = params;
  return request<any>(`/api/v1/operations/${param0}/leadership-recovery`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    params: { ...queryParams },
    data: body,
    ...(options || {}),
  });
}
