// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 GET /api/v1/operations/${param0}/leadership */
export async function getLeadershipTransfer(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.getLeadershipTransferParams,
  options?: { [key: string]: any }
) {
  const { operationId: param0, ...queryParams } = params;
  return request<API.LeadershipOperation>(
    `/api/v1/operations/${param0}/leadership`,
    {
      method: "GET",
      params: { ...queryParams },
      ...(options || {}),
    }
  );
}
