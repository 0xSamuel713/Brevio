# 0.4.0 功能验证记录

0.4.0 保留全部原始条目。样本通过表示在指定样本验证了主要结果，部分验证表示仍有明确场景缺少证据，待服务联测表示远端服务不可用。所有项目的 ARM64 真机验收仍保持开放。 本次重点回归 0.3.0 的 42 个部分验证项目。操作说明见 [回归复现](REGRESSION.md)，云服务前置条件见 [联测记录](CLOUD.md)。

|上版分组|样本通过|部分验证|待服务联测|合计|
|---|---:|---:|---:|---:|
|样本通过|83|0|0|83|
|部分验证|37|5|0|42|
|待服务联测|0|0|4|4|
|合计|120|5|4|129|

验收步骤为目标场景，执行范围以实际检查列为准。模拟器结果包含前版已有样本证据和本版回归。

|编号|原始需求|上版|本次结论|证据来源|实际检查与边界|验收步骤|
|---|---|---|---|---|---|---|
|F001|打开及阅读 PDF|样本通过|样本通过|EngineTest.renderAndRelease、ReaderUiTest|密码打开、页色、旋转及翻页|打开 colors.pdf，核对两页颜色与关闭后释放|
|F002|单页阅读模式|样本通过|样本通过|EngineTest.renderAndRelease、ReaderUiTest|密码打开、页色、旋转及翻页|单页前进再返回，页码与内容同步|
|F003|连续滚动阅读模式|样本通过|样本通过|scrollAndSwipe|纵向滑动更新页码，横向往返|竖向跨页滚动，检查当前位置和反向滚动|
|F004|横向及纵向阅读|样本通过|样本通过|scrollAndSwipe|纵向滑动更新页码，横向往返|切换横向翻页与纵向滚动，核对起始页|
|F005|双页阅读模式|样本通过|样本通过|layoutAndJump|跳至第 1001 页，双页、末页边界、网格|双页步进两页，末尾奇数页不越界|
|F006|全屏阅读|样本通过|样本通过|gesturesAndFullScreen|双击复位、多指缩放倍率改变、全屏切换|轻触隐藏工具栏，系统返回恢复|
|F007|双指缩放|样本通过|样本通过|gesturesAndFullScreen|双击复位、多指缩放倍率改变、全屏切换|双指连续放大至上限再缩回，不露出无效区域|
|F008|双击放大|样本通过|样本通过|gesturesAndFullScreen|双击复位、多指缩放倍率改变、全屏切换|双击偏离中央的文字，放大后再双击复位|
|F009|自动适应屏幕宽度|部分验证|样本通过|fitPixels、aspectRatios、extremeScroll|1∶6 长页切换适页和适宽后测红色覆盖宽度，另测极端比例和四个旋转方向|适宽后横竖屏切换，纵向拖到页底|
|F010|自动适应页面大小|部分验证|样本通过|fitPixels、aspectRatios、extremeScroll|1∶6 长页切换适页和适宽后测红色覆盖宽度，另测极端比例和四个旋转方向|适页后确认四边完整|
|F011|页面旋转|样本通过|样本通过|EngineTest.renderAndRelease、ReaderUiTest|密码打开、页色、旋转及翻页|旋转四次回到原方向，核对标记与链接|
|F012|指定页码跳转|样本通过|样本通过|layoutAndJump|跳至第 1001 页，双页、末页边界、网格|输入首尾页和非法页，限制越界|
|F013|页面缩略图|样本通过|样本通过|layoutAndJump|跳至第 1001 页，双页、末页边界、网格|网格选择中间页并返回单页|
|F014|PDF 目录导航|样本通过|样本通过|navigationSearchAndExport|目录目标与附件字节|点 Chapter Two 跳到第二页|
|F015|书签功能|样本通过|样本通过|resumeFavoriteAndBookmark、libraryLifecycle|书签增删、收藏筛选和恢复第 2 页|增删书签后重开确认|
|F016|自动保存上次阅读位置|样本通过|样本通过|resumeFavoriteAndBookmark、libraryLifecycle|书签增删、收藏筛选和恢复第 2 页|关闭再打开恢复页码，关闭恢复开关后从首页读|
|F017|支持密码保护的 PDF|样本通过|样本通过|EngineTest.renderAndRelease、ReaderUiTest|密码打开、页色、旋转及翻页|locked.pdf 空口令、错口令及 sample-password 依次试读|
|F018|支持大型 PDF 文件|部分验证|部分验证|rasterSearchWhilePaging、longDocumentDuringSearch|115 MB 非稀疏合成图像文档及 1001 页样本搜索，交错读取首中末页，未测真实复杂扫描件内存峰值|long.pdf 首页、中页、尾页及大偏移读取。真实大扫描件仍需测|
|F019|支持 PDF 内部及外部链接|部分验证|样本通过|linksAndAttachment、linkDialogs、externalLinkIntent|四向坐标、点击内部跳转、取消外链、确认后拦截并核对浏览器 Intent，未访问外部网站|点页内链接跳页，外链取消后不启动浏览器|
|F020|支持 PDF 内嵌附件|部分验证|样本通过|linksAndAttachment|提取附件、写入并比对内容，拒绝原件作为输出及不存在的附件索引|导出 navigation.pdf 附件，内容为 Local PDF，超限提示|
|F021|支持 PDF 图层显示（视渲染引擎能力实现）|部分验证|样本通过|layeredVisibility|双层 PDF 校验默认隐藏、锁定、切换及恢复后的渲染像素，原件摘要不变|layers.pdf 关闭和恢复红色图层，源文件不变|
|F022|全文关键词搜索|样本通过|样本通过|findBothDirections|4 处命中、首尾循环、两类高亮像素|查 reader，核对两个结果|
|F023|搜索结果高亮|样本通过|样本通过|findBothDirections|4 处命中、首尾循环、两类高亮像素|核对当前框及同页其他命中，旋转后再核对|
|F024|上一个及下一个搜索结果|样本通过|样本通过|findBothDirections|4 处命中、首尾循环、两类高亮像素|前后循环并跨页返回|
|F025|显示搜索结果数量|样本通过|样本通过|findBothDirections|4 处命中、首尾循环、两类高亮像素|比对手工计数，命中上限须显示截断|
|F026|支持中文、英文、日文及其他 Unicode 语言|样本通过|样本通过|unicodeAndSearch、indexAndRejectDifferentDocument|中日文、重音字符、大小写和索引前后|分别测试中英日混排和组合字符|
|F027|支持大小写匹配|样本通过|样本通过|unicodeAndSearch、indexAndRejectDifferentDocument|中日文、重音字符、大小写和索引前后|比较 Reader 和 reader 大小写匹配|
|F028|后台建立搜索索引|样本通过|样本通过|unicodeAndSearch、indexAndRejectDifferentDocument|中日文、重音字符、大小写和索引前后|索引前后命中一致，切后台暂停|
|F029|大型文件搜索时不得阻塞 UI|部分验证|样本通过|rasterSearchWhilePaging、longDocumentDuringSearch|115 MB 非稀疏合成图像文档及 1001 页样本搜索，交错读取首中末页，未测真实复杂扫描件内存峰值|大文档搜索中继续翻页，换查询取消旧结果|
|F030|添加文字评论|样本通过|样本通过|overwriteReplyEditDeleteAndMerge|评论新增、修改、删除、回复、合并去重、原件重开|添加中文评论并重开读取|
|F031|添加便签|样本通过|样本通过|overwriteReplyEditDeleteAndMerge|评论新增、修改、删除、回复、合并去重、原件重开|在指定位置轻触创建便签，取消不新增|
|F032|文字高亮|部分验证|样本通过|stylesSurviveMerge|四种批注类型、导出后的可见像素、重复导入和数量校验|拖动高亮区域，重开核对位置|
|F033|文字下划线|部分验证|样本通过|stylesSurviveMerge|四种批注类型、导出后的可见像素、重复导入和数量校验|正反向划线后核对下边缘|
|F034|文字删除线|部分验证|样本通过|stylesSurviveMerge|四种批注类型、导出后的可见像素、重复导入和数量校验|框选文字后核对中线位置|
|F035|自由手写|部分验证|样本通过|stylesSurviveMerge|四种批注类型、导出后的可见像素、重复导入和数量校验|绘制连续曲线并核对回读|
|F036|画笔涂鸦|样本通过|样本通过|drawingAndHistory|绘制、改色、线宽、透明度、撤销重做|多次抬笔形成独立笔画|
|F037|橡皮擦|样本通过|样本通过|eraseStrokePrecisely|笔迹命中和边框空白排除|斜线边框空白处不擦除，点击线段删除|
|F038|调整画笔颜色|部分验证|样本通过|drawingAndHistory、stylesSurviveMerge|界面选色与滑块、检查导出颜色、7 pt 线宽与约 50% 透明度，保留同位置不同样式|切换笔色后核对导出像素|
|F039|调整画笔粗细|部分验证|样本通过|drawingAndHistory、stylesSurviveMerge|界面选色与滑块、检查导出颜色、7 pt 线宽与约 50% 透明度，保留同位置不同样式|比较细线与粗线宽度|
|F040|调整批注透明度|部分验证|样本通过|drawingAndHistory、stylesSurviveMerge|界面选色与滑块、检查导出颜色、7 pt 线宽与约 50% 透明度，保留同位置不同样式|重叠不同透明度笔迹检查混色|
|F041|查看全部评论|样本通过|样本通过|overwriteReplyEditDeleteAndMerge|评论新增、修改、删除、回复、合并去重、原件重开|跨页批注列表核对页码和定位|
|F042|回复评论|样本通过|样本通过|overwriteReplyEditDeleteAndMerge|评论新增、修改、删除、回复、合并去重、原件重开|回复后重开检查父子关系|
|F043|修改及删除评论|样本通过|样本通过|overwriteReplyEditDeleteAndMerge|评论新增、修改、删除、回复、合并去重、原件重开|修改回复、尝试删除带回复父项，再依次删除|
|F044|撤销及重做|样本通过|样本通过|drawingAndHistory|绘制、改色、线宽、透明度、撤销重做|撤销后重做，新增操作清空重做栈|
|F045|保存批注至原始 PDF|部分验证|样本通过|preserveChangedOriginalAndRestore、overwriteReplyEditDeleteAndMerge|外部时间戳变化拒绝覆盖，模拟写入失败、恢复失败保留备份，及正常写回重开|对本地可写副本执行覆盖，校验回读与失败恢复|
|F046|另存为新的 PDF|样本通过|样本通过|navigationSearchAndExport|副本含批注，原件无批注|另存副本可读，原件内容不变|
|F047|填写 PDF 交互式表单|样本通过|样本通过|formPreview、formRoundTrip|AcroForm 表单预览、日期、文字、列表及按钮回读|fields.pdf 读出交互字段并预览修改|
|F048|输入文字|样本通过|样本通过|formPreview、formRoundTrip|AcroForm 表单预览、日期、文字、列表及按钮回读|改写 Sample 后保存回读|
|F049|输入数字|样本通过|样本通过|numericAndClearForm、blankFormCopy|负小数、清空文字及整份表单另存，原件不变|录入负数与小数后重新读取|
|F050|输入日期|样本通过|样本通过|formPreview、formRoundTrip|AcroForm 表单预览、日期、文字、列表及按钮回读|插入当天日期，保存核对文本|
|F051|勾选复选框|样本通过|样本通过|formPreview、formRoundTrip|AcroForm 表单预览、日期、文字、列表及按钮回读|切换复选框，预览和重开核对勾选|
|F052|单选按钮|样本通过|样本通过|formPreview、formRoundTrip|AcroForm 表单预览、日期、文字、列表及按钮回读|同组选择另一项，核对互斥|
|F053|下拉选择菜单|样本通过|样本通过|formPreview、formRoundTrip|AcroForm 表单预览、日期、文字、列表及按钮回读|选择第二项，重开检查选中索引|
|F054|保存表单内容|样本通过|样本通过|formPreview、formRoundTrip|AcroForm 表单预览、日期、文字、列表及按钮回读|另存后核对控件值及原件|
|F055|清除表单内容|样本通过|样本通过|numericAndClearForm、blankFormCopy|负小数、清空文字及整份表单另存，原件不变|清空本页文字，再另存整份空白副本，对照原件|
|F056|支持 AcroForm|部分验证|样本通过|multipageFields、formRoundTrip|第二页改值保留第一页，整表清空副本保留只读字段，仍不支持 XFA|按 AcroForm 类型读取控件，XFA 明确提示|
|F057|支持在普通非交互式 PDF 上添加填写内容|样本通过|样本通过|signedAndTypedCopy|手写、缩写、日期与文字轮廓作为墨迹保存，核对笔画数|普通 PDF 输入姓名并放置，重开核对墨迹|
|F058|支持表单填写后分享|样本通过|样本通过|savedCopiesThroughIntents|对已填写与已签署副本分别发出 SEND 和 VIEW，检查接收页|表单另存后分享，接收端核对字段|
|F059|手写签名|样本通过|样本通过|signaturePadAndPlacement|签名板绘制，放置后移动、缩放、整体删除和再放置|手写多笔并放置，保存后重开|
|F060|输入文字生成签名|样本通过|样本通过|signedAndTypedCopy|手写、缩写、日期与文字轮廓作为墨迹保存，核对笔画数|输入文字，切换签名字体并核对轮廓|
|F061|导入签名图片|部分验证|样本通过|signatureTraceAndLocalStorage|白底与透明 PNG 提取、拒绝空白 JPEG、加密替换读取、无效替换保留旧笔迹及删除|导入白底黑字图，确认提取线段|
|F062|保存常用签名|部分验证|样本通过|signatureTraceAndLocalStorage|白底与透明 PNG 提取、拒绝空白 JPEG、加密替换读取、无效替换保留旧笔迹及删除|常用签名存取与删除，复核替换确认|
|F063|添加姓名缩写|样本通过|样本通过|signedAndTypedCopy|手写、缩写、日期与文字轮廓作为墨迹保存，核对笔画数|输入姓名缩写，放置后重开|
|F064|添加日期|样本通过|样本通过|signedAndTypedCopy|手写、缩写、日期与文字轮廓作为墨迹保存，核对笔画数|插入当天日期，核对本地日期|
|F065|调整签名大小|部分验证|样本通过|signatureEdgeAndSpeech、signaturePadAndPlacement|边角放大、越界移动钳制、位置和尺寸检查、整组删除与重新放置|放置前调宽，放置后微调尺寸不越界|
|F066|调整签名位置|部分验证|样本通过|signatureEdgeAndSpeech、signaturePadAndPlacement|边角放大、越界移动钳制、位置和尺寸检查、整组删除与重新放置|四向微移最后一组签名，核对落点|
|F067|删除及重新添加签名|样本通过|样本通过|signaturePadAndPlacement|签名板绘制，放置后移动、缩放、整体删除和再放置|整组删除，重新放置并撤销|
|F068|保存已签署的 PDF|样本通过|样本通过|signedAndTypedCopy|手写、缩写、日期与文字轮廓作为墨迹保存，核对笔画数|签署副本重开核对，检查原件|
|F069|分享已签署的 PDF|样本通过|样本通过|savedCopiesThroughIntents|对已填写与已签署副本分别发出 SEND 和 VIEW，检查接收页|分享签署副本，接收端核对签名|
|F070|最近打开的文件|样本通过|样本通过|libraryLifecycle|近期排序、单条和批量移除测试记录，原件保留|打开两份文件，最近列表顺序正确|
|F071|收藏文件|样本通过|样本通过|resumeFavoriteAndBookmark、libraryLifecycle|书签增删、收藏筛选和恢复第 2 页|收藏与取消收藏后重开复核|
|F072|本地 PDF 文件扫描（仅在用户授权范围内）|部分验证|样本通过|foldersAndCopy|真实授权树扫描、大小及时间顺序、名称匹配、复制内容校验|选授权根目录，递归搜索子目录，确认不越界|
|F073|文件夹浏览|样本通过|样本通过|系统选择器、ReaderQA03|扫描子目录、按大小排序、搜索 Seed、打开文件|逐层进入和返回文件夹|
|F074|文件名称搜索|样本通过|样本通过|系统选择器、ReaderQA03|扫描子目录、按大小排序、搜索 Seed、打开文件|名称筛选子串并清空条件|
|F075|文件重命名|样本通过|样本通过|authorizedFolder|在授权目录创建专用文件，复制比对摘要、改名、移动、删除，检查书签迁移|改名后重开新路径确认|
|F076|文件删除|样本通过|样本通过|authorizedFolder|在授权目录创建专用文件，复制比对摘要、改名、移动、删除，检查书签迁移|删除测试副本，取消时保留|
|F077|文件复制|样本通过|样本通过|authorizedFolder|在授权目录创建专用文件，复制比对摘要、改名、移动、删除，检查书签迁移|复制至授权目录，比对字节|
|F078|文件移动|样本通过|样本通过|authorizedFolder|在授权目录创建专用文件，复制比对摘要、改名、移动、删除，检查书签迁移|在支持移动的同一服务内移动，核对原路径|
|F079|文件分享|样本通过|样本通过|系统分享、sharePayloads|系统选择器分享给阅读器，验证只读 URI 与两页内容|发送 PDF 并由接收端打开|
|F080|文件排序|部分验证|样本通过|foldersAndCopy|真实授权树扫描、大小及时间顺序、名称匹配、复制内容校验|切换名称、大小、日期排序|
|F081|显示文件大小|样本通过|样本通过|authorizedFolder、目录界面|1.76 kB、124.25 kB、修改时间，提供方没有创建时间|比对系统文件大小，未知值不伪造|
|F082|显示创建及修改日期|部分验证|部分验证|foldersAndCopy|提供方返回修改时间，创建时间的秒和毫秒换算已测。此设备未返回真实创建时间|检查创建与修改时间，提供方可能不返回创建时间|
|F083|清除单个阅读记录|样本通过|样本通过|libraryLifecycle|近期排序、单条和批量移除测试记录，原件保留|移除一个记录，原文件保留|
|F084|清除全部阅读记录|部分验证|样本通过|clearIsolatedLibrary|独立 SQLite 库中清空 25 条历史、收藏及书签，原文件仍存在|清空最近记录，核对授权与收藏|
|F085|从其他 Android App 接收 PDF|样本通过|样本通过|savedCopiesThroughIntents|对已填写与已签署副本分别发出 SEND 和 VIEW，检查接收页|从文件应用查看或分享给本应用|
|F086|支持设置为默认 PDF 阅读器|部分验证|样本通过|default4.log|模拟器系统选择始终后强制停止，再次发送隐式 VIEW 直接进入阅读器，测后清除默认|在 Android 默认打开方式选择本应用|
|F087|支持 Android Storage Access Framework|样本通过|样本通过|authorizedFolder、系统文件选择器|本地授权树、子目录读写，重启后仍可访问|授予和撤销 URI 权限后分别重开|
|F088|Google Drive|待服务联测|待服务联测|外部服务|需要登录并暴露对应 SAF 服务，未测试远端读写|系统文件选择器连接 Drive 并读写副本|
|F089|Dropbox|待服务联测|待服务联测|外部服务|需要登录并暴露对应 SAF 服务，未测试远端读写|系统文件选择器连接 Dropbox 并读写副本|
|F090|Microsoft OneDrive|待服务联测|待服务联测|外部服务|需要登录并暴露对应 SAF 服务，未测试远端读写|系统文件选择器连接 OneDrive 并读写副本|
|F091|Android 系统文件选择器|样本通过|样本通过|authorizedFolder、系统文件选择器|本地授权树、子目录读写，重启后仍可访问|取消选择保持原状，选择 PDF 正常打开|
|F092|可选的云端文件保存|待服务联测|待服务联测|外部服务|需要登录并暴露对应 SAF 服务，未测试远端读写|另存至已授权云目录，重开比对|
|F093|可选的阅读记录同步|样本通过|样本通过|recordsRoundTrip|新格式导出、重复导入、合并书签、位置开关、拒绝内容不匹配|同一 PDF 交换页码，拒绝同大小异内容记录|
|F094|可选的批注同步|部分验证|样本通过|stylesSurviveMerge、overwriteReplyEditDeleteAndMerge|同位置不同样式保留、重复合并不增条目、回复关联，本地 JSON 手动交换|导入批注两次验证去重，拒绝不同页面内容|
|F095|可选的书签同步|样本通过|样本通过|recordsRoundTrip|新格式导出、重复导入、合并书签、位置开关、拒绝内容不匹配|导入书签保留本地条目并去重|
|F096|Light Mode|部分验证|样本通过|themePreference|切换主题并核对明暗区域实际像素和开关|切换亮色界面，重启确认|
|F097|Dark Mode|部分验证|样本通过|themePreference|切换主题并核对明暗区域实际像素和开关|切换暗色界面，重启确认|
|F098|Night Reading Mode|部分验证|样本通过|displayPixels|对同一红色色块核对夜读、暖纸、反色及恢复后的 RGB|夜读模式降低白底亮度|
|F099|Sepia 护眼模式|部分验证|样本通过|displayPixels|对同一红色色块核对夜读、暖纸、反色及恢复后的 RGB|暖纸模式检查颜色|
|F100|阅读亮度调整|样本通过|样本通过|displayControls|切换三种滤镜和原色，核对亮度与常亮窗口标志|调整窗口亮度，退出恢复系统值|
|F101|保持屏幕常亮|样本通过|样本通过|displayControls|切换三种滤镜和原色，核对亮度与常亮窗口标志|常亮开关仅影响阅读窗口|
|F102|阅读模式颜色反转|部分验证|样本通过|displayPixels|对同一红色色块核对夜读、暖纸、反色及恢复后的 RGB|切换反色再恢复原色|
|F103|PDF 文字选择|样本通过|样本通过|selectionAndClipboard、sharePayloads|重排选中 Reader，剪贴板一致，校验纯文本分享载荷|重排中长按并调整选择范围|
|F104|复制文字|样本通过|样本通过|selectionAndClipboard、sharePayloads|重排选中 Reader，剪贴板一致，校验纯文本分享载荷|复制选区并粘贴比对|
|F105|分享选中文字|部分验证|样本通过|selectionAndClipboard|实际选择 Reader，点击分享，在系统选择器边界拦截验证 MIME 和选区文本|发送选区并检查接收文本无多余内容|
|F106|Text-to-Speech 文字朗读|部分验证|样本通过|offlineVoice、signatureEdgeAndSpeech|离线合成文件、启动及停止静音播报回调、跨段处理 Unicode 代理对|离线语音朗读选区、停读、缺包提示|
|F107|PDF Reflow 文字重排阅读模式|样本通过|样本通过|selectionAndClipboard、sharePayloads|重排选中 Reader，剪贴板一致，校验纯文本分享载荷|重排调整字号，核对段落与阅读顺序|
|F108|Android 打印功能|部分验证|部分验证|printPageRange、系统预览|优化包系统预览两页并取消，另测指定第二页渲染回读，未联测实体打印机|系统打印选定页范围，核对预览及取消|
|F109|TalkBack 无障碍支持|部分验证|部分验证|TalkBack、界面语义|TalkBack 键盘焦点经过颜色，线宽由 2 调到 3 pt、透明度由 100% 调到 99%，未进行完整盲操作|开启 TalkBack，遍历顶栏、页码与弹窗焦点|
|F110|English|部分验证|样本通过|localeDialogs|系统逐项设置应用语言，打开阅读页、链接页码、显示选项、表单和设置并验证标签|切英文检查提示和截断|
|F111|简体中文|部分验证|样本通过|localeDialogs|系统逐项设置应用语言，打开阅读页、链接页码、显示选项、表单和设置并验证标签|切简中检查提示和截断|
|F112|繁体中文|部分验证|样本通过|localeDialogs|系统逐项设置应用语言，打开阅读页、链接页码、显示选项、表单和设置并验证标签|切繁中检查提示和截断|
|F113|Bahasa Melayu|部分验证|样本通过|localeDialogs|系统逐项设置应用语言，打开阅读页、链接页码、显示选项、表单和设置并验证标签|切马来文检查长标签和换行|
|F114|日本語|部分验证|样本通过|localeDialogs|系统逐项设置应用语言，打开阅读页、链接页码、显示选项、表单和设置并验证标签|切日文检查控件和提示|
|F115|Recent|样本通过|样本通过|libraryToReaderAndBack|从最近打开、显示文件名、阅读设置、更多及返回|最近页进入文档再返回|
|F116|All Files|样本通过|样本通过|系统选择器、ReaderQA03|扫描子目录、按大小排序、搜索 Seed、打开文件|所有文件选择目录并浏览|
|F117|Favorites|样本通过|样本通过|resumeFavoriteAndBookmark、libraryLifecycle|书签增删、收藏筛选和恢复第 2 页|收藏筛选后打开文档|
|F118|Cloud Files|部分验证|部分验证|系统选择器与文件提供方|新增文件服务登录与无提供方时的分享提示。已检查本地入口，未登录云端|云文件入口打开系统服务|
|F119|Settings|样本通过|样本通过|themePreference|明暗开关与首选项同步|打开设置并修改偏好，重开检查|
|F120|返回|样本通过|样本通过|libraryToReaderAndBack|从最近打开、显示文件名、阅读设置、更多及返回|返回先关弹窗再回书库|
|F121|文件名称|样本通过|样本通过|libraryToReaderAndBack|从最近打开、显示文件名、阅读设置、更多及返回|长名称显示省略，页面仍可操作|
|F122|搜索|样本通过|样本通过|findBothDirections|4 处命中、首尾循环、两类高亮像素|顶栏打开搜索并输入关键词|
|F123|阅读设置|样本通过|样本通过|libraryToReaderAndBack|从最近打开、显示文件名、阅读设置、更多及返回|阅读设置中切换适宽与重排|
|F124|更多功能|样本通过|样本通过|libraryToReaderAndBack|从最近打开、显示文件名、阅读设置、更多及返回|更多打开表单与图层|
|F125|Comment|样本通过|样本通过|临时样本批注|便签入口与新增|快捷便签打开编辑器并保存|
|F126|Highlight|部分验证|样本通过|highlightFromShortcut|快捷高亮进入编辑器，拖动绘制、检查颜色像素并打开保存对话框|快捷高亮直接进入高亮工具|
|F127|Draw|样本通过|样本通过|drawingAndHistory|绘制、改色、线宽、透明度、撤销重做|快捷绘制直接进入画笔|
|F128|Fill & Sign|样本通过|样本通过|signaturePadAndPlacement|签名板绘制，放置后移动、缩放、整体删除和再放置|快捷填写签名打开签名板|
|F129|Share|样本通过|样本通过|系统分享、sharePayloads|系统选择器分享给阅读器，验证只读 URI 与两页内容|快捷分享打开系统选择器|

