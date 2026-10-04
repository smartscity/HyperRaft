// @ts-ignore
/* eslint-disable */
import { request } from "@umijs/max";

/** 此处后端没有提供注释 GET /api/v1/cluster */
export async function getCluster(options?: { [key: string]: any }) {
  return request<API.Cluster>("/api/v1/cluster", {
    method: "GET",
    ...(options || {}),
  });
}
