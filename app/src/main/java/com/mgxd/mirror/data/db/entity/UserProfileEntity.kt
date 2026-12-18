package com.mgxd.mirror.data.db.entity

/**
 * 用户画像实体。
 * 存储通过学习逐步积累的"数字镜像"特征。单例行（id=1）。
 */
data class UserProfileEntity(
    val id: Long = 1L,

    // ---- 基础身份 ----
    var identity: String = "",          // 学生 / 上班族 / 自由职业 / 其他
    var identityDetail: String = "",    // 具体职务/身份细节，如"高三学生""后端工程师"
    var nickname: String = "",          // 用户对"自己"的称呼
    var mirrorName: String = "另一个我", // 「另一个我」自己的名字（局域网共享时展示给访客）

    // ---- 作息 ----
    var wakeTime: String = "07:00",     // 起床基准时间
    var sleepTime: String = "23:00",    // 睡觉基准时间
    var commuteTime: String = "08:30",  // 出门通勤基准时间
    var workStart: String = "09:00",    // 工作/学习开始
    var workEnd: String = "18:00",      // 工作/学习结束

    // ---- 性格与语言风格 ----
    var personality: String = "",       // 如：内向、理性
    var interests: String = "",         // 兴趣爱好
    var catchphrases: String = "",      // 口头禅，分号分隔
    var toneWords: String = "",         // 语气词，分号分隔
    var emojiStyle: String = "",        // 常用表情
    var decisionStyle: String = "",     // 决策习惯
    var emotionPattern: String = "",    // 情绪反应模式

    // ---- 硬性约束（JSON 数组），如 [{"day":3,"time":"06:40","title":"早课起床"}]
    var hardConstraints: String = "[]",

    // ---- 语言风格（从聊天中提取，供 AI 模仿）----
    var languageStyle: String = "",     // 如"常用哈哈哈、救命，喜欢用～，习惯不加句号"

    // ---- 心理学画像（JSON，存储大五人格等维度，由 PsychologyProfile 编解码）----
    var psychologyProfile: String = "{}",

    // ---- 主动消息程度：0=关闭 1=低 2=中 3=高 ----
    var activeLevel: Int = 2,

    // ---- 主动追问开关：1=开启 0=关闭 ----
    var askEnabled: Boolean = true,

    // ---- 学习状态 ----
    var learningProgress: Int = 0,      // 0-100（由 AI 动态评估）
    var learningEvidence: String = "",  // AI 给出的缺失项/评估依据（换行分隔，供任务卡展示）
    var personaLocked: Boolean = false, // 人格锁定：开启后不学习、不写记忆库、不更新画像
    var lockPin: String = "",           // 隐私锁 PIN（用于删除/重置的二次校验，空=未设置）
    var speechCorrections: String = "[]", // 口吻纠正记录（JSON 数组，元素 {"o":原句,"c":改写,"t":时间戳} 或旧的纯字符串）
    var speechPatterns: String = "",    // 由 AI 从口吻纠正记录中总结出的说话规律（v2.1）
    var chatSummary: String = "",       // 早期对话的滚动摘要（超出上下文窗口时使用）（兼容字段，v2.1 起由 chat_summary 表承担）
    var onboardingDone: Boolean = false,

    var updatedAt: Long = System.currentTimeMillis()
)