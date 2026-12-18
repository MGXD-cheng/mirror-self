package com.mgxd.mirror.data.db

import android.content.Context
import com.mgxd.mirror.data.db.dao.ApiConfigDao
import com.mgxd.mirror.data.db.dao.ChatMessageDao
import com.mgxd.mirror.data.db.dao.ChatSummaryDao
import com.mgxd.mirror.data.db.dao.DiaryDao
import com.mgxd.mirror.data.db.dao.EntityAskDao
import com.mgxd.mirror.data.db.dao.FactMemoryDao
import com.mgxd.mirror.data.db.dao.ScheduleEventDao
import com.mgxd.mirror.data.db.dao.UsageLogDao
import com.mgxd.mirror.data.db.dao.UserProfileDao

/**
 * 数据访问入口：单例持有各 DAO。
 */
class AppDatabase private constructor(context: Context) {

    private val helper = MirrorDbHelper(context.applicationContext)

    val userProfileDao = UserProfileDao(helper)
    val scheduleEventDao = ScheduleEventDao(helper)
    val chatMessageDao = ChatMessageDao(helper)
    val apiConfigDao = ApiConfigDao(helper)
    val factMemoryDao = FactMemoryDao(helper)
    val entityAskDao = EntityAskDao(helper)
    val diaryDao = DiaryDao(helper)
    val usageLogDao = UsageLogDao(helper)
    val chatSummaryDao = ChatSummaryDao(helper)

    /**
     * 关闭底层连接（备份恢复前必须调用）。
     * SQLiteOpenHelper 关闭后，再次 getWritableDatabase() 会自动重新打开，
     * 所以恢复完成、重启 App 后各 DAO 仍可正常工作。
     */
    fun closeDatabase() {
        try {
            helper.close()
        } catch (e: Exception) {
            // 忽略
        }
    }

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: AppDatabase(context).also { INSTANCE = it }
            }
        }
    }
}