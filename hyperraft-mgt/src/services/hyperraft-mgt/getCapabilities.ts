// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 GET /api/v1/capabilities */
export async function getCapabilities(options?: { [key: string]: any }) {
  return request<API.ControlCapabilities>("/api/v1/capabilities", {
    method: "GET",
    ...(options || {}),
  });
}
