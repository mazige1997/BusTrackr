// EXE 入口：启动横幅 + 崩溃兜底 + 启动服务
process.env.TRACKR_EXE = "1";
process.env.TRACKR_HOST = process.env.TRACKR_HOST || "127.0.0.1";
process.env.TRACKR_PORT = process.env.TRACKR_PORT || "8620";

console.log("==========================================");
console.log("  BusTrackr 追客 · 实时公交看板");
console.log("==========================================");
console.log("正在启动，请稍候…");

// 双击闪退兜底：异常不再直接退出，窗口保留信息供查看
function keepAlive(tag, err) {
  console.error(`\n[BusTrackr] ${tag}: ${err && err.message ? err.message : err}`);
  console.error("请截图反馈该信息。窗口保持打开，按 Ctrl+C 退出…");
  setInterval(() => {}, 1 << 30);
}
process.on("uncaughtException", (e) => keepAlive("未捕获异常", e));
process.on("unhandledRejection", (e) => keepAlive("未处理的 Promise 拒绝", e));

require("./server.js");
