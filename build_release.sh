#!/usr/bin/env bash
# ============================================================
# 「自己」Release 打包脚本 v1.1
#
# 由于 AGP 9.0 在 ARM64/proot 环境下 packageRelease 存在
# "资源包(ap_)未合并进 APK" 的兼容性 bug（任务谎报成功），
# 本脚本在 assembleRelease 之后手动合并资源并重新签名。
#
# v1.1 新增发版自检：
#   - 校验传入版本号与 build.gradle.kts 的 versionName 是否一致
#   - 检查 CHANGELOG.md 是否已有该版本条目
#   - 结束时输出体积 / MD5 / 待补事项
#
# 用法: ./build_release.sh [versionName]   （默认 1.0）
# 输出: /sdcard/Download/自己_v{version}.apk
# ============================================================
set -e

cd "$(dirname "$0")"
VERSION="${1:-1.0}"
OUT_NAME="自己_v${VERSION}.apk"
RELEASE_DIR="app/build/outputs/apk/release"
KEYSTORE="keystore/release.jks"
KS_PASS="mgxd2026"
AAPT2="/root/Android/build-tools/35.0.0/aapt2"
APKSIGNER="/root/Android/build-tools/35.0.0/apksigner"

# ---------- 发版前自检 ----------
echo "▶ 0/4 发版自检 ..."

GRADLE_VER="$(grep -m1 'versionName' app/build.gradle.kts | grep -oP '"\K[^"]+')"
GRADLE_CODE="$(grep -m1 'versionCode' app/build.gradle.kts | grep -oP '\K[0-9]+')"
VERSION_WARN=0
CHANGELOG_WARN=0

if [ "$VERSION" != "$GRADLE_VER" ]; then
    VERSION_WARN=1
    echo "   ⚠ 版本号不一致：脚本参数 v$VERSION，但 build.gradle.kts 是 v$GRADLE_VER"
    echo "     打出来的包实际版本会是 v$GRADLE_VER（覆盖安装可能被系统当作同版本）"
else
    echo "   ✓ 版本号一致: v$VERSION (versionCode $GRADLE_CODE)"
fi

if [ -f CHANGELOG.md ] && grep -q "^## \[${VERSION}\]" CHANGELOG.md; then
    echo "   ✓ CHANGELOG.md 已有 [$VERSION] 条目"
else
    CHANGELOG_WARN=1
    echo "   ⚠ CHANGELOG.md 里还没有 [$VERSION] 条目，打完包记得补"
fi

# ---------- 构建 ----------
echo "▶ 1/4 构建 assembleRelease ..."
export GRADLE_USER_HOME=/root/.gradle
./gradlew assembleRelease --no-daemon

echo "▶ 2/4 检查资源是否已打包 ..."
# 注意：这里必须临时关掉 set -e
# 因为下面用 python 的退出码(0=完整 / 1=缺失)做分支判断，
# 在 set -e 下非 0 会直接杀掉整个脚本，导致修复流程永远走不到。
set +e
python3 - <<'PY'
import zipfile, sys
p = "app/build/outputs/apk/release/app-release.apk"
z = zipfile.ZipFile(p)
names = z.namelist()
if "resources.arsc" in names and "AndroidManifest.xml" in names:
    print("   资源已完整，无需修复 ✓")
    sys.exit(0)
print("   发现资源缺失，进入手动修复流程")
sys.exit(1)
PY

FIX_NEEDED=$?
set -e

if [ "$FIX_NEEDED" = "0" ]; then
    FIXED="$RELEASE_DIR/app-release.apk"
else
    echo "▶ 3/4 合并资源并重新签名 ..."
    python3 - <<'PY'
import zipfile, shutil
apk  = "app/build/outputs/apk/release/app-release.apk"
res  = "app/build/intermediates/linked_resources_binary_format/release/processReleaseResources/linked-resources-binary-format-release.ap_"
fix  = "app/build/outputs/apk/release/app-release-fixed.apk"
shutil.copy(apk, fix)
zin  = zipfile.ZipFile(res)
zout = zipfile.ZipFile(fix, "a", zipfile.ZIP_DEFLATED)
existing = set(zout.namelist())
added = 0
for info in zin.infolist():
    if info.filename not in existing and not info.filename.startswith("META-INF/"):
        zout.writestr(info, zin.read(info.filename))
        added += 1
zout.close(); zin.close()
print(f"   已合并 {added} 个资源条目")
PY
    "$APKSIGNER" sign \
        --ks "$KEYSTORE" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
        --out "$RELEASE_DIR/app-release-final.apk" "$RELEASE_DIR/app-release-fixed.apk"
    FIXED="$RELEASE_DIR/app-release-final.apk"
fi

echo "▶ 4/4 输出到 Download ..."
cp "$FIXED" "/sdcard/Download/$OUT_NAME"

# ---------- 产物信息 ----------
APK_PATH="/sdcard/Download/$OUT_NAME"
SIZE="$(du -h "$APK_PATH" | cut -f1)"
MD5="$(md5sum "$APK_PATH" | cut -d' ' -f1)"
ENTRIES="$(unzip -l "$APK_PATH" 2>/dev/null | tail -1 | awk '{print $2}')"

echo ""
echo "=========================================="
echo " ✅ 打包完成: $APK_PATH"
echo "    版本: v$GRADLE_VER (versionCode $GRADLE_CODE)"
echo "    包名: com.mgxd.mirror"
echo "    签名: MirrorSelf (release.jks)"
echo "    体积: $SIZE | 条目: $ENTRIES"
echo "    MD5 : $MD5"
echo "=========================================="

if [ "$VERSION_WARN" = "1" ] || [ "$CHANGELOG_WARN" = "1" ]; then
    echo ""
    echo "⚠ 待处理："
    if [ "$VERSION_WARN" = "1" ]; then
        echo "   · 版本号不一致：把 build.gradle.kts 的 versionName/versionCode 改成 v$VERSION 后重打"
    fi
    if [ "$CHANGELOG_WARN" = "1" ]; then
        echo "   · 在 CHANGELOG.md 补 [${VERSION}] 段落，记录本次改动"
    fi
    echo ""
fi
