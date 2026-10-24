// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 GET /api/v1/groups/${param0}/state */
export async function getGroupReplicaState(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.getGroupReplicaStateParams,
  options?: { [key: string]: any }
) {
  const { groupId: param0, ...queryParams } = params;
  return request<API.GroupReplicaState>(`/api/v1/groups/${param0}/state`, {
    method: "GET",
    params: {
      ...queryParams,
    },
    ...(options || {}),
  });
}
