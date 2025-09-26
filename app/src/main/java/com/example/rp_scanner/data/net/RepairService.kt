package com.example.rp_scanner.data.net

import retrofit2.http.GET
import retrofit2.http.Query

// Defining the response
data class RepairImageResponse(
    val rp: String?,
    val imageId: String?,
    val imageUrl: String?
)

interface RepairService {
    // Example: GET /api/repair-image?rp=RP123456
    @GET("api/repair-image")
    suspend fun fetchRepairImage(@Query("rp") rp: String): RepairImageResponse
}
