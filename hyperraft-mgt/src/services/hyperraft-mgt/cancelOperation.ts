// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 DELETE /api/v1/operations/${param0} */
export async function cancelOperation(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.cancelOperationParams,
  options?: { [key: string]: any }
) {
  const { operationId: param0, ...queryParams } = params;
  return request<API.Operation>(`/api/v1/operations/${param0}`, {
    method: "DELETE",
    params: { ...queryParams },
    ...(options || {}),
  });
}
