package com.example.android_project.data

import com.google.gson.JsonObject
import retrofit2.Response
import retrofit2.http.GET

interface AppApiService {

    // 최신 앱 버전 ({"latest": {versionCode, versionName, notes[], downloadUrl}}), 로그인 필요 없음
    @GET("api/app/version")
    suspend fun latest(): Response<JsonObject>
}
