# TVPhotoPlayer（Android TV 数字标牌）

运行在 Android TV / 电视盒子上的数字标牌应用：全屏轮播本地素材（图片+视频），
素材从 Firebase Storage 按门店自动同步，断网时继续播放本地缓存。

## 功能

- **播放**：素材按文件名顺序全屏循环。图片默认显示 10 秒（设置页可改 3–120 秒），
  视频播完自动切下一个。屏幕常亮、横屏锁定、隐藏系统栏
- **素材同步**：每 10 分钟对比云端 `stores/{门店ID}/` 目录，新素材下载、
  已删除的本地同步删除（md5 对比，只传变化的文件）。断网静默跳过，播本地缓存
- **开机自启**：注册为系统桌面（HOME），开机直达播放界面；另有开机广播兜底
- **遥控器**：
  - 左 / 右键：上一个 / 下一个素材
  - 菜单键 或 2 秒内连按 4 次返回键：进设备设置页
  - 设置页里可改门店ID、图片时长，以及退出应用

## 首次部署一台设备

1. U盘拷入 APK，在电视的文件管理器中安装（需在设置里允许"未知来源"安装）
2. 打开应用 → 自动进入设置页 → 用遥控器输入该店的门店ID → 保存
3. 系统弹出"选择桌面应用"时选择本应用并选"始终"（这样开机直接进播放）
4. 联网后 10 秒内开始下载素材，之后每 10 分钟自动检查更新

## Firebase 配置（一次性，管理端）

1. 打开 [Firebase 控制台](https://console.firebase.google.com) → 添加项目（关不关 Analytics 都行）
2. 项目里添加 Android 应用，包名填 `com.example.tvphotoplayer`
3. 下载 `google-services.json`，放到本项目 `app/` 目录下（没有此文件项目也能编译，只是不同步）
4. 左侧 Build → Storage → 开始使用，然后把规则（Rules）改为：

```
rules_version = '2';
service firebase.storage {
  match /b/{bucket}/o {
    match /stores/{storeId}/{file} {
      allow read: if true;   // 标牌设备无人值守，素材公开可读
      allow write: if false; // 只允许从控制台/管理端上传
    }
  }
}
```

5. 上传素材：Storage 页面按 `stores/门店ID/` 建目录上传图片视频。
   文件名决定播放顺序，建议 `01_xxx.jpg`、`02_xxx.mp4` 这样命名

支持的格式：图片 jpg/png/webp/bmp/gif，视频 mp4/mkv/webm/mov/m4v/3gp/ts/avi
（视频编码建议 H.264 + AAC，老盒子兼容性最好）

## 打 release APK（U盘侧载用）

**第一次需要生成签名密钥**（在项目根目录执行，密码自己定并记牢——
以后升级 APK 必须用同一个密钥，否则要先卸载重装）：

```
keytool -genkeypair -v -keystore signage-release.jks -alias signage ^
  -keyalg RSA -keysize 2048 -validity 36500 ^
  -storepass 你的密码 -keypass 你的密码 -dname "CN=Signage"
```

然后把 `keystore.properties.example` 复制为 `keystore.properties`，填入密码。
（这两个文件都已在 .gitignore 里，不会进版本库）

**打包**：

```
gradlew.bat assembleRelease
```

产物在 `app/build/outputs/apk/release/app-release.apk`，拷到U盘即可。
没配置 keystore 时会自动用 debug 签名打包，测试阶段也能装。

**升级已部署的设备**：U盘拷入新 APK 直接覆盖安装（签名一致时保留所有设置和已缓存素材）。

## 技术说明

- minSdk 21（Android 5.0+，兼容老电视盒子），targetSdk 34
- 视频播放用 androidx.media3 (ExoPlayer)；Firebase BoM 锁定 32.8.1
  （最后一个支持 minSdk 21 的版本，勿随意升级）
- 素材缓存在应用私有目录（`Android/data/com.example.tvphotoplayer/files/media/门店ID/`），
  不需要任何存储权限
- 开机自启：Android 10+ 依赖"设为默认桌面"；部分老设备/山寨固件不弹桌面选择器时
  由 BOOT_COMPLETED 广播兜底
