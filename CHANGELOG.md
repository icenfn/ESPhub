更新日志
 
0.1.2 - 2026-12-06
 
Fix
 
- 烧录/导出页：错误弹窗直接展示真实错误，移除固定"请查看日志"
- 错误日志(诊断)页：改为独立页面，标题栏承载刷新/自检/清空，不再复用主页容器
- 开源许可页：删除多余 GroupHeader ，标题交由 SubScreen 提供

0.1.1 - 2026-12-06

Feat

- 导航重构： AppNav → NavHost 根导航；主页自带标题栏、USB按钮、底部导航；设置/诊断/开源许可基于 SubScreen 做独立页面，返回栈正常
- 烧录页：固件空卡片整体点击选文件；非空仅右上角添加，行保留编辑删除
- 导出页：恢复芯片型号下拉(auto+全型号)，置于波特率上方
- 设置页：主题色圆点移右侧，移除颜色文字
- 开源许可：弹窗改独立滚动页，点击条目跳转库主页

Fix

- Manifest补回 USB_DEVICE_ATTACHED  intent‑filter与meta‑data，修复USB权限拿不到问题
- 移除无用签名级权限 android.permission.DUMP 
-  ProgressSheet 回退旧实现，删减多余提示、复制Toast
