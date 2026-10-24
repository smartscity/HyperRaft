// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 POST /api/v1/groups/${param0}/leadership-transfers */
export async function prepareLeadershipTransfer(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.prepareLeadershipTransferParams,
  body: API.TransferTarget,
  options?: { [key: string]: any }
) {
  const { groupId: param0, ...queryParams } = params;
  return request<any>(`/api/v1/groups/${param0}/leadership-transfers`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    params: { ...queryParams },
    data: body,
    ...(options || {}),
  });
}
