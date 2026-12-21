/**
 * 对外接口的<b>传输契约</b>（请求 / 响应 DTO），由 {@code web} 与 {@code service} 平级共享。
 *
 * <h2>为什么不在 {@code com.eda.web} 下</h2>
 * 这些类型原本放在 {@code com.eda.web}，于是 {@code DoorsDataQueryService} 必须
 * {@code import com.eda.web.resp.*} —— <b>服务层反向依赖 Web 层</b>。
 * 当它们与 Controller 同处一个包时，这个依赖方向是看不见的；一旦分包就会暴露出来。
 * 放进独立的 {@code dto} 包后，依赖方向变成两边都指向 {@code dto}：
 *
 * <pre>
 *   web ─────┐
 *            ├──▶ dto（契约）
 *   service ─┘
 * </pre>
 *
 * <p>因此约定：**DTO 只描述"怎么传"，不承载业务逻辑，也不依赖 service / connector / store**；
 * {@code dto} 不许反向依赖 {@code web} 或 {@code service}（否则又会绕回环）。
 *
 * @see com.eda.dto.req
 * @see com.eda.dto.resp
 */
package com.eda.dto;
