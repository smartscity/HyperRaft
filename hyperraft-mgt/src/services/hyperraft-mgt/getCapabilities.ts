// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 GET /api/v1/capabilities */
export async function getCapabilities(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.getCapabilitiesParams,
  options?: { [key: string]: any }
) {
  return request<API.ControlCapabilities>("/api/v1/capabilities", {
    method: "GET",
    params: {
      ...params,
    },
    ...(options || {}),
  });
}
