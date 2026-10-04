// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 GET /api/v1/groups */
export async function listGroups(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.listGroupsParams,
  options?: { [key: string]: any }
) {
  return request<API.StringPage>("/api/v1/groups", {
    method: "GET",
    params: {
      // limit has a default value: 20
      limit: "20",
      ...params,
    },
    ...(options || {}),
  });
}
