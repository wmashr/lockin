package com.lockin.studyguard

import android.app.Application
import com.lockin.studyguard.data.InstalledAppRepository
import com.lockin.studyguard.data.LockInRepository
import com.lockin.studyguard.sync.WindowsLanSyncClient

class LockInApplication : Application() {
    lateinit var repository: LockInRepository
        private set
    lateinit var installedApps: InstalledAppRepository
        private set
    lateinit var windowsSyncClient: WindowsLanSyncClient
        private set

    override fun onCreate() {
        super.onCreate()
        repository = LockInRepository(this)
        installedApps = InstalledAppRepository(this)
        windowsSyncClient = WindowsLanSyncClient(this, repository)
        com.lockin.studyguard.data.AlKeywordCorpus.preloadAsync(this)
    }
}
