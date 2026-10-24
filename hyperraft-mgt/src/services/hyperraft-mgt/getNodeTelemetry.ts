// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 GET /api/v1/inventory/nodes/${param0}/telemetry */
export async function getNodeTelemetry(
  // 叠加生成的Param类型 (非body参数swagger默认没有生成对象)
  params: API.getNodeTelemetryParams,
  options?: { [key: string]: any }
) {
  const { nodeId: param0, ...queryParams } = params;
  return request<API.TelemetryPage>(
    `/api/v1/inventory/nodes/${param0}/telemetry`,
    {
      method: "GET",
      params: {
        // limit has a default value: 20
        limit: "20",

        ...queryParams,
      },
      ...(options || {}),
    }
  );
}
