# 合成快照样例

DOORS 库里**没有任何链接数据**（全部模块 outLinks/inLinks 均为 0），
因此链接/入链的 Java 侧管道（解析 → 落库 → API）用这份**手工构造的快照**验证。

它是一个标准的 drop 契约产物，目录名以 `snapshot_` 开头（`LocalDropConnector` 按此前缀筛选）。

## 用途

```bash
# 1) 打包并投递（目录名必须以 snapshot_ 开头）
cd samples && zip -q -r snapshot_synthetic.zip snapshot_synthetic && cd ..
curl -X POST -F "file=@samples/snapshot_synthetic.zip" http://127.0.0.1:8090/api/drop

# 2) 触发导入
curl -X POST http://127.0.0.1:8090/api/extractions \
  -H 'Content-Type: application/json' \
  -d '{"dataSourceId":"doors-dxl-drop","modulePath":"/synthetic/module"}'
```

## 覆盖的契约特性

| 特性 | 样例体现 |
|------|---------|
| 显式层级 | 对象 2、3 的 `parentAbs=1` |
| 软删除 | 对象 3 `deleted=true` |
| 基线状态 | 对象 3 `modified=true` |
| 属性 | 对象 2 的 `Priority=High`、`Object Text=正文` |
| 出链 / 入链 | `2 -> 3`（OUT）、`3 -> 2`（IN） |
| 基线 | `0.1`，含标注 |
| 视图 | `Synthetic view` |
| 末列含 TAB | 对象 3 的 `text` 写成 `含\t制表符的正文`，验证末列拼接不截断 |
