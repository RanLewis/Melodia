// 调试用拦截器脚本：不上报，只把捕获到的接口数据打到应用日志里。
// 用法：设置 → 网络 → 拦截器 → 打开「启用拦截器」，把本文件内容贴进「拦截器 JS 脚本」，
//      再在每个想看的接口上打开开关（或最上方「全部上报」一次性打开）。
// 重要：日志级别必须是「详细/DEBUG」，否则 release 包看不到 melodia.log 输出。
//      Android：设置 → 关于 → 日志级别 → 详细；桌面：设置 → 日志级别 → 详细。
// 日志位置：Android 设置→关于→导出日志；桌面 <dataDir>/logs/app_log_0.txt。

function onCapture(event) {
  // event = { path, method, request, response, ts }
  // request / response 是字符串（可能是 JSON，也可能是空串）
  var req = event.request || '';
  var resp = event.response || '';

  var head = '===== CAPTURE ' + (event.ts || '') + ' =====\n'
    + 'path   : ' + event.path + '\n'
    + 'method : ' + event.method + '\n'
    + 'reqLen : ' + req.length + '  respLen: ' + resp.length;

  // 先打摘要，确认接口和长度对不对
  melodia.log(head);

  // 请求体：尝试美化 JSON，失败则原样打印
  melodia.log('--- REQUEST ---\n' + pretty(req));

  // 响应体：同样处理；若太长，日志系统按行写入，这里不截断以便看全
  melodia.log('--- RESPONSE ---\n' + pretty(resp));

  melodia.log('===== END ' + event.path + ' =====');
}

// 把 JSON 字符串格式化成缩进文本；非 JSON 或解析失败则原样返回。
function pretty(text) {
  if (!text) return '(empty)';
  try {
    return JSON.stringify(JSON.parse(text), null, 2);
  } catch (e) {
    return text;
  }
}
