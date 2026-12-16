# ESPhub 项目约定

- APK 通过 `.github/workflows/release.yml` 构建，不要默认在本地打包。
- 日常代码修改不触发 GitHub Actions 构建；只有用户明确要求构建 APK 或需要发布时，才使用 GitHub workflow。
- `build_local.sh` 保留在仓库中，不要删除，也不要将其作为默认构建方式。
- 不要在本地做编译校验（包括 `gradle compile*`、本地打包）；构建/校验交由 GitHub Actions，仅在用户明确要求构建或发布时使用 workflow。
