package com.example.rp_scanner.data

import com.example.rp_scanner.data.net.ApiClient
import com.example.rp_scanner.data.net.RepairImageResponse
import com.example.rp_scanner.data.net.RepairService

class RepairRepository {
    private val api = ApiClient.retrofit.create(RepairService::class.java)

    // Function to fetch the image based on the RP, calls API function
    suspend fun fetchRepairImage(rp: String): RepairImageResponse {
        return api.fetchRepairImage(rp)
    }
}
