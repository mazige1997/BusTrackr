# 公开签名说明

本仓库的 Release APK 使用随仓库分发的公开密钥库签名，任何人都可以用同一份配置复现完全相同的签名结果。

| 项 | 值 |
|---|---|
| 密钥库 | `signing/bustrackr.jks` |
| 别名 | `bustrackr` |
| storepass / keypass | `bustrackr` |
| 算法 | RSA 2048 / SHA384withRSA |
| 有效期 | 10000 天 |
| SHA-256 | `97:04:CD:A5:94:53:7D:DA:9B:2F:0A:39:C4:E9:9F:97:B1:0C:28:DB:0F:4E:84:85:4D:64:E3:EC:60:60:B7:65` |

校验：

```bash
keytool -list -v -keystore signing/bustrackr.jks -storepass bustrackr
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

> 这是**开源协作/可复现构建**用的公开签名，不是安全边界：任何人都可拿到私钥。
> 如果你要发布面向公众的正式版本，请替换成自己私有保管的密钥库，并把口令移出仓库（Gradle 可从环境变量读取）。
> 因为签名身份不同，替换密钥后用户需要先卸载旧版才能安装。
