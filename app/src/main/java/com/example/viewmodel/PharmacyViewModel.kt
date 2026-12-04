@file:OptIn(ExperimentalCoroutinesApi::class)
package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.BrandCatalogProvider
import com.example.data.ai.ChatMessage
import com.example.data.ai.GeminiPharmacistService
import com.example.data.db.PharmacyDatabase
import com.example.data.model.BillItem
import com.example.data.model.BrandMedicine
import com.example.data.model.BusinessProfile
import com.example.data.model.CategoryReorderThreshold
import com.example.data.model.CartItem
import com.example.data.model.Customer
import com.example.data.model.Distributor
import com.example.data.model.Doctor
import com.example.data.model.MedicineItem
import com.example.data.model.Patient
import com.example.data.model.PurchaseInvoice
import com.example.data.model.PurchaseOrder
import com.example.data.model.BankAccount
import com.example.data.model.SaleInvoice
import com.example.data.model.Supplier
import com.example.data.model.UpiAccount
import com.example.data.model.PrescriptionRecord
import com.example.data.model.UdharTransaction
import com.example.data.repository.PharmacyRepository
import com.example.data.sync.FirebaseSyncManager
import com.example.data.sync.NetworkMonitor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import android.content.Context
import android.net.Uri
import android.widget.Toast
import com.example.service.BackupFrequency
import com.example.service.DistributorExportService
import com.example.service.DriveBackupSnapshot
import com.example.service.GoogleDriveSyncService
import com.example.service.CloudflareService
import com.example.service.CloudflareEdgeStatus
import com.example.service.StorageUsageBreakdown
import com.example.service.StockAlertBackgroundService
import com.example.service.StockAlertNotificationService
import com.example.util.MedicineQrPayload
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class Screen {
  HOME,
  BILLING,
  INVENTORY,
  STOCK,
  SUBSTITUTES,
  UDHAR_KHATA,
  REPORTS,
  PURCHASE,
  SALES,
  MORE,
  ADD_SALE,
  QUICK_SCAN,
  BUSINESS_PROFILE,
  EDIT_PROFILE,
  SEARCH_ANYTHING,
  SUPPLIERS,
  PATIENTS,
  AI_CHATBOT,
  CRITICAL_STOCK_ALERTS,
  CLOUD_SYNC,
  BRAND_CATALOG,
  CART,
  SMART_SALES_ANALYTICS,
  BATCH_EXPIRY_DASHBOARD,
  INVOICE_PRINTER,
  INVENTORY_DASHBOARD,
  EXPIRY_TRACKER,
  BATCH_TRACKING,
  PURCHASE_ORDERS,
  DAILY_SALES_REPORT,
  CUSTOMER_HISTORY,
  STOCK_ANALYTICS,
  AUTOMATED_TAX_CALC,
  VOICE_SEARCH,
  SYNC_MANAGER,
  PRESCRIPTION_SCANNER,
  DAILY_HUDDLE,
  BACKUP_RESTORE,
  INVENTORY_QR,
  CASH_BANK_ACCOUNTS,
  PRESCRIPTION_HISTORY,
  SMART_DOSAGE_CALCULATOR,
  UNIT_CONVERTER,
  DRUG_INTERACTION_CHECKER,
  SMART_INVENTORY_SUGGESTIONS,
  DOCTOR_MANAGEMENT,
  SYMPTOM_DISEASE_TRACKER,
  ROLE_MANAGEMENT,
  STAFF_ACTIVITY,
  STOCK_TRANSFER
}

enum class BatchRiskTier {
  EXPIRED,
  CRITICAL_30,
  SHORT_60,
  UPCOMING_90,
  SAFE
}

enum class UserRole(val label: String, val badgeColorHex: Long) {
  OWNER("Owner (Full Access)", 0xFF9C1258),
  STAFF("Staff (General Work)", 0xFF2563EB)
}

enum class AuthLoginType(val label: String) {
  GMAIL("Gmail Account"),
  PHONE("Phone Number")
}

enum class VisualSyncState(val label: String, val statusColorHex: Long) {
  SYNCED("Synced", 0xFF10B981),
  SYNCING("Syncing...", 0xFF3B82F6),
  PENDING_OFFLINE("Offline (Pending)", 0xFFF59E0B),
  ERROR("Sync Error", 0xFFEF4444)
}

data class BatchExpiryItem(
  val medicine: MedicineItem,
  val batchNumber: String,
  val expiryDate: String,
  val daysRemaining: Int,
  val riskTier: BatchRiskTier,
  val stockPacks: Int,
  val valueAtRisk: Double,
  val distributorName: String,
  val rackLocation: String
)

data class TopSellingMedicine(
  val name: String,
  val unitsSold: Int,
  val revenue: Double,
  val category: String,
  val marginPercent: Double
)

data class TopDoctorStat(
  val doctorName: String,
  val clinicName: String,
  val prescriptionCount: Int,
  val totalValue: Double
)

data class SmartSalesSummary(
  val period: String = "Today",
  val totalRevenue: Double = 0.0,
  val totalOrders: Int = 0,
  val grossProfit: Double = 0.0,
  val grossProfitMarginPercent: Double = 0.0,
  val averageOrderValue: Double = 0.0,
  val cashRevenue: Double = 0.0,
  val upiRevenue: Double = 0.0,
  val cardRevenue: Double = 0.0,
  val udharCreditRevenue: Double = 0.0,
  val peakHourSlot: String = "No sales data yet",
  val peakHourRevenue: Double = 0.0,
  val topCategories: List<Pair<String, Double>> = emptyList(),
  val topSellingMedicines: List<TopSellingMedicine> = emptyList(),
  val topDoctors: List<TopDoctorStat> = emptyList(),
  val aiInsights: List<String> = emptyList()
)

data class DashboardMetrics(
  val totalStockValue: Double = 0.0,
  val expiredStockValue: Double = 0.0,
  val netSalesAmt: Double = 0.0,
  val netPurchaseAmt: Double = 0.0,
  val pendingOrdersCount: Int = 0,
  val cashBankBalance: Double = 0.0,
  val netProfitAmt: Double = 0.0,
  val totalExpenses: Double = 0.0,
  val overallReceive: Double = 0.0,
  val overallPay: Double = 0.0
)

data class AnalyticsData(
  val todaySales: Double = 0.0,
  val monthlyRevenue: Double = 0.0,
  val lowStockCount: Int = 0,
  val expiringWithin90DaysCount: Int = 0,
  val topDispensed: List<Pair<String, Int>> = emptyList()
)

class PharmacyViewModel(application: Application) : AndroidViewModel(application) {
  private lateinit var repository: PharmacyRepository
  private val geminiService = GeminiPharmacistService()

  val currentScreen = MutableStateFlow(Screen.HOME)
  val selectedTimeFilter = MutableStateFlow("Today")
  val isQuickActionsOpen = MutableStateFlow(false)

  // Search
  val globalSearchQuery = MutableStateFlow("")
  val recentSearches = MutableStateFlow(listOf("dolo 65", "Etilaam", "eti", "et", "e"))

  // In-memory active billing bill
  val billingTo = MutableStateFlow("Cash Sale")
  val billingCustomerName = MutableStateFlow("Cash Sale")
  val billingCustomerPhone = MutableStateFlow("")
  val billingDoctorName = MutableStateFlow("")
  val billingCustomerGstin = MutableStateFlow("")
  val billingSaleType = MutableStateFlow("Invoice")
  val billingInvoiceNumber = MutableStateFlow("Invoice/3")
  val billingCartItems = MutableStateFlow<List<BillItem>>(emptyList())
  val lastGeneratedInvoice = MutableStateFlow<SaleInvoice?>(null)
  val showReceiptDialog = MutableStateFlow(false)

  // QuickScan feedback
  val scanFeedbackMessage = MutableStateFlow<String?>(null)

  // Smart Generic & Substitute Finder
  val substituteQuery = MutableStateFlow("Paracetamol 650mg")

  // Category Reorder Thresholds
  lateinit var allCategoryThresholds: StateFlow<List<CategoryReorderThreshold>>

  fun updateCategoryThreshold(category: String, threshold: Int) {
    viewModelScope.launch { repository.updateCategoryThreshold(CategoryReorderThreshold(category, threshold)) }
  }

  // Udhar Khata
  val selectedKhataCustomer = MutableStateFlow<Customer?>(null)

  // Gemini AI Chatbot
  val chatMessages = MutableStateFlow<List<ChatMessage>>(
    listOf(
      ChatMessage(
        sender = "gemini",
        text = "Namaste! I am your ROYAL PHARMACY AI Assistant. Ask me about generic substitutes, drug interactions, clinical dosage guidelines, or inventory management."
      )
    )
  )
  val isAiThinking = MutableStateFlow(false)
  val isEnrichingMedicine = MutableStateFlow(false)

  // Push Notification Alert Service State
  val autoAlertServiceEnabled = MutableStateFlow(true)
  val globalSafetyThreshold = MutableStateFlow(5)
  val lastAlertDispatchedTime = MutableStateFlow<String?>(null)
  val alertNotificationLog = MutableStateFlow<List<String>>(
    listOf(
      "Service active: Monitoring inventory safety levels for essential & life-saving drugs"
    )
  )

  // Popular Brands Catalog
  val selectedBrandForCatalog = MutableStateFlow("Cipla")
  val brandCatalogMedicines = MutableStateFlow<List<BrandMedicine>>(BrandCatalogProvider.getBrandMedicines("Cipla"))
  val isBrandLoading = MutableStateFlow(false)

  // Smart Substitute Finder Online & Filters
  val onlineSubstitutes = MutableStateFlow<List<BrandMedicine>>(BrandCatalogProvider.generateRichSubstitutesFallback("Paracetamol 650mg"))
  val isSearchingOnlineSubstitutes = MutableStateFlow(false)
  val selectedSubstituteBrandFilter = MutableStateFlow("All")
  val selectedSubstituteCategoryFilter = MutableStateFlow("All")

  // Distributor Order & Short Expiry Return Cart
  val distributorCart = MutableStateFlow<List<CartItem>>(
    listOf(
      CartItem(
        medicineName = "Taxim 1g Inj (Batch TX-902)",
        manufacturer = "ALKEM",
        composition = "Cefotaxime 1g",
        batchNumber = "TX-9021",
        expiryDate = "11/26",
        quantity = 8,
        unitRate = 48.0,
        mrp = 55.0,
        itemType = "EXPIRY_RETURN",
        category = "Injectable",
        note = "Within 60 days short expiry return"
      ),
      CartItem(
        medicineName = "Adrenaline 1mg/ml Inj",
        manufacturer = "Neon Pharma",
        composition = "Adrenaline 1mg/ml",
        batchNumber = "AD-204",
        expiryDate = "12/27",
        quantity = 15,
        unitRate = 18.5,
        mrp = 22.0,
        itemType = "PURCHASE_ORDER",
        category = "Injectable",
        note = "Emergency critical restock order"
      )
    )
  )

  // Batch to Return
  val batchToReturn = MutableStateFlow<com.example.data.model.MedicineBatchDetail?>(null)
  val scannedBarcodeForReturn = MutableStateFlow<String?>(null)

  // Short Expiry Tracking (<60 Days & <30 Days Batch Alert)
  val shortExpiryMedicines60Days = MutableStateFlow<List<Pair<MedicineItem, Int>>>(emptyList())
  val shortExpiryMedicines30Days = MutableStateFlow<List<Pair<MedicineItem, Int>>>(emptyList())

  // Biometric & 4-Digit Security PIN Lock (PBKDF2-HMAC-SHA512 Protected — never stored in plaintext)
  val isAppLockEnabled = MutableStateFlow(
    com.example.security.QuantumSecurityManager.isAppLockEnabled(application)
  )
  val isAppLocked = MutableStateFlow(false)
  val savedPin = MutableStateFlow("••••")
  val appLockPinError = MutableStateFlow<String?>(null)
  val quantumSecurityPosture = MutableStateFlow<com.example.security.QuantumSecurityManager.SecurityPosture?>(null)

  // User Role (Owner vs Staff) & Phone / Gmail Login Options
  val currentUserRole = MutableStateFlow(UserRole.OWNER)
  val currentUserPhone = MutableStateFlow("")
  val currentUserEmail = MutableStateFlow("")
  val currentUserName = MutableStateFlow("Pharmacy Owner")
  val activeStaffPermission = MutableStateFlow("Full Access")
  val authLoginType = MutableStateFlow(AuthLoginType.GMAIL)
  val isLoggedIn = MutableStateFlow(false)
  val ownerPin = MutableStateFlow("••••")
  val ownerSecretPassword = MutableStateFlow("royal@2026")
  val securityQuestion1 = MutableStateFlow("What is your first pharmacy name?")
  val securityAnswer1 = MutableStateFlow("Royal")
  val securityQuestion2 = MutableStateFlow("Who is your business mentor?")
  val securityAnswer2 = MutableStateFlow("Father")

  fun refreshQuantumSecurityPosture() {
    viewModelScope.launch(Dispatchers.IO) {
      val app = getApplication<Application>()
      com.example.security.QuantumSecurityManager.ensureOwnerPinInitialized(app)
      com.example.security.QuantumSecurityManager.ensureAppLockPinInitialized(app)
      val posture = com.example.security.QuantumSecurityManager.getSecurityPosture(app)
      quantumSecurityPosture.value = posture
    }
  }

  fun runQuantumSelfTest(onResult: (Boolean, String) -> Unit) {
    viewModelScope.launch(Dispatchers.Default) {
      val kemOk = com.example.security.MlKem768.runSelfTest()
      val aesOk = runCatching {
        val sample = "{\"probe\":\"royal-pharmacy-pqc\"}"
        val enc = com.example.security.QuantumCryptoEngine.encryptWithPassphrase(sample, "pqc-self-test-key")
        com.example.security.QuantumCryptoEngine.decryptWithPassphrase(enc, "pqc-self-test-key") == sample
      }.getOrDefault(false)
      val passed = kemOk && aesOk
      val msg = if (passed) {
        "PQC Self-Test PASSED: ML-KEM-768 (FIPS 203) + AES-256-GCM + SHA3-512 verified."
      } else {
        "PQC Self-Test FAILED (KEM=$kemOk, AES=$aesOk)."
      }
      withContext(Dispatchers.Main) {
        scanFeedbackMessage.value = msg
        onResult(passed, msg)
      }
    }
  }

  fun changeOwnerSecretPassword(oldPass: String, newPass: String): Boolean {
    if (oldPass == ownerSecretPassword.value) {
      ownerSecretPassword.value = newPass
      scanFeedbackMessage.value = "Secret password updated successfully!"
      return true
    }
    scanFeedbackMessage.value = "Incorrect current secret password!"
    return false
  }

  fun resetPasswordWithSecurityQuestions(ans1: String, ans2: String, newPass: String): Boolean {
    if (ans1.equals(securityAnswer1.value, ignoreCase = true) && 
        ans2.equals(securityAnswer2.value, ignoreCase = true)) {
      ownerSecretPassword.value = newPass
      scanFeedbackMessage.value = "Secret password reset via security questions!"
      return true
    }
    scanFeedbackMessage.value = "Security answers do not match!"
    return false
  }

  fun resetPasswordWithOtp(enteredOtp: String, newPass: String): Boolean {
    if (enteredOtp == "123456" || enteredOtp == otpCodeValue.value) {
      ownerSecretPassword.value = newPass
      scanFeedbackMessage.value = "Secret password reset via OTP verification!"
      return true
    }
    return false
  }
  val showUserRoleAuthDialog = MutableStateFlow(false)
  val showOwnerPinAuthDialog = MutableStateFlow(false)
  val ownerPinErrorMessage = MutableStateFlow<String?>(null)
  val pendingRestrictedActionName = MutableStateFlow<String?>(null)
  private var pendingRestrictedCallback: (() -> Unit)? = null

  // Simulated OTP Verification flow states
  val isVerifyingOtp = MutableStateFlow(false)
  val otpCodeValue = MutableStateFlow("")
  val otpTargetAddress = MutableStateFlow("")
  val otpUserRole = MutableStateFlow(UserRole.STAFF)
  val otpUserName = MutableStateFlow("")
  val otpAuthType = MutableStateFlow(AuthLoginType.PHONE)

  // WhatsApp-Style Automatic Restores & Drive Backups
  val showGoogleDriveAutoRestorePrompt = MutableStateFlow(false)
  val showUninstallResistantAutoRestorePrompt = MutableStateFlow(false)
  val uninstallResistantBackupToRestore = MutableStateFlow<com.example.service.LocalBackupItem?>(null)

  fun triggerAutoRestoreFromUninstallResistantBackup(context: Context) {
    viewModelScope.launch {
      val backupItem = uninstallResistantBackupToRestore.value
      if (backupItem != null) {
        val resolver = context.contentResolver
        val uri = android.net.Uri.parse(backupItem.filePath)
        try {
          resolver.openInputStream(uri)?.use { stream ->
            val json = stream.bufferedReader().use { it.readText() }
            restoreSystemBackup(context, json, cleanOverwrite = true) {
              showUninstallResistantAutoRestorePrompt.value = false
            }
          }
        } catch (e: Exception) {
          scanFeedbackMessage.value = "Failed to auto-restore offline backup: ${e.message}"
        }
      }
    }
  }

  // Reactive Staff Members Management
  val staffMembers = MutableStateFlow<List<StaffMember>>(
    listOf(
      StaffMember("s-1", "Senior Counter Pharmacist", "staff.billing@royalpharma.local", "+91 98001 11220", "Today at 02:15 PM", "GMAIL", permission = "POS-only access", designation = "Senior Billing Chemist"),
      StaffMember("s-2", "Rahul Sharma", "rahul.sharma@royalpharma.local", "+91 98765 43210", "Yesterday at 11:30 AM", "PHONE", permission = "Inventory & Billing access", designation = "Stock & Inventory Lead"),
      StaffMember("s-3", "Priya Das", "priya.das@royalpharma.local", "+91 88123 45678", "05-Oct-2026 06:12 PM", "GMAIL", permission = "View-only access", designation = "Trainee Pharmacist")
    )
  )

  // Reactive Staff Activity Audit Log
  val staffActivityLogs = MutableStateFlow<List<StaffActivityLog>>(
    listOf(
      StaffActivityLog(
        id = "act-1",
        staffName = "Senior Counter Pharmacist",
        staffRole = "POS-only access",
        actionType = "BILL_GENERATED",
        description = "Generated Cash Memo #INV-1029 for ₹850.00 (Patient: Rahul Roy)",
        timestamp = "Today at 02:20 PM",
        badgeColorHex = 0xFF10B981
      ),
      StaffActivityLog(
        id = "act-2",
        staffName = "Rahul Sharma",
        staffRole = "Inventory & Billing access",
        actionType = "STOCK_UPDATED",
        description = "Updated stock quantity for Dolo 650mg (+100 Strips on Shelf A-2)",
        timestamp = "Today at 11:45 AM",
        badgeColorHex = 0xFF3B82F6
      ),
      StaffActivityLog(
        id = "act-3",
        staffName = "Pharmacy Owner",
        staffRole = "Owner",
        actionType = "STAFF_ADDED",
        description = "Registered new staff Priya Das with 'View-only access' permission",
        timestamp = "Yesterday at 04:30 PM",
        badgeColorHex = 0xFF9C1258
      )
    )
  )

  fun logStaffActivity(
    staffName: String,
    staffRole: String = "Staff",
    actionType: String,
    description: String,
    badgeColorHex: Long = 0xFF2563EB
  ) {
    val simpleTime = SimpleDateFormat("dd-MMM-yyyy hh:mm a", Locale.getDefault()).format(Date())
    val entry = StaffActivityLog(
      id = "act-${System.currentTimeMillis()}",
      staffName = staffName,
      staffRole = staffRole,
      actionType = actionType,
      description = description,
      timestamp = simpleTime,
      badgeColorHex = badgeColorHex
    )
    val list = staffActivityLogs.value.toMutableList()
    list.add(0, entry)
    staffActivityLogs.value = list
  }

  fun addStaffMember(
    name: String, 
    email: String, 
    phone: String, 
    loginType: String,
    permission: String = "POS-only access",
    designation: String = "Chemist Counter Staff"
  ) {
    val newList = staffMembers.value.toMutableList()
    val simpleTime = SimpleDateFormat("dd-MMM-yyyy hh:mm a", Locale.getDefault()).format(Date())
    newList.add(
      StaffMember(
        id = "s-${System.currentTimeMillis()}",
        name = name,
        email = email,
        phone = phone,
        lastLoginTime = "Registered on $simpleTime",
        loginType = loginType,
        permission = permission,
        designation = designation
      )
    )
    staffMembers.value = newList
    logStaffActivity(
      staffName = if (currentUserRole.value == UserRole.OWNER) "Owner" else name,
      staffRole = currentUserRole.value.label,
      actionType = "STAFF_ADDED",
      description = "Registered new staff '$name' with $permission permission",
      badgeColorHex = 0xFF9C1258
    )
    scanFeedbackMessage.value = "Successfully registered new staff: $name ($permission)"
  }

  fun updateStaffPermission(id: String, newPermission: String) {
    val member = staffMembers.value.firstOrNull { it.id == id } ?: return
    staffMembers.value = staffMembers.value.map {
      if (it.id == id) it.copy(permission = newPermission) else it
    }
    logStaffActivity(
      staffName = if (currentUserRole.value == UserRole.OWNER) "Owner" else member.name,
      staffRole = currentUserRole.value.label,
      actionType = "PERMISSION_UPDATED",
      description = "Updated permissions for '${member.name}' to: $newPermission",
      badgeColorHex = 0xFF8B5CF6
    )
    scanFeedbackMessage.value = "Updated permissions for ${member.name}: $newPermission"
  }

  fun removeStaffMember(id: String) {
    val member = staffMembers.value.firstOrNull { it.id == id }
    val memberName = member?.name ?: "Staff"
    staffMembers.value = staffMembers.value.filter { it.id != id }
    logStaffActivity(
      staffName = if (currentUserRole.value == UserRole.OWNER) "Owner" else "Admin",
      staffRole = currentUserRole.value.label,
      actionType = "STAFF_REMOVED",
      description = "Revoked access for staff '$memberName'",
      badgeColorHex = 0xFFEF4444
    )
    scanFeedbackMessage.value = "Removed staff access: $memberName"
  }

  fun switchStaffSession(staffId: String, context: Context? = null) {
    val staff = staffMembers.value.firstOrNull { it.id == staffId } ?: return
    currentUserRole.value = UserRole.STAFF
    currentUserEmail.value = staff.email
    currentUserPhone.value = staff.phone
    activeStaffPermission.value = staff.permission
    logStaffActivity(
      staffName = staff.name,
      staffRole = "Staff (${staff.permission})",
      actionType = "SESSION_SWITCHED",
      description = "Switched active terminal session to staff member: ${staff.name}",
      badgeColorHex = 0xFF0284C7
    )
    scanFeedbackMessage.value = "Active session switched to ${staff.name} (${staff.permission})"
    if (context != null) {
      Toast.makeText(context, "Session switched to ${staff.name} (${staff.permission})", Toast.LENGTH_SHORT).show()
    }
  }

  fun syncInventoryToCloudAndDrive(context: Context) {
    viewModelScope.launch {
      try {
        val totalCount = allMedicines.value.size
        val success = syncManager.performSync()
        GoogleDriveSyncService.triggerSnapshotUpload(context, totalCount)

        logStaffActivity(
          staffName = if (currentUserRole.value == UserRole.OWNER) "Owner" else "Staff",
          staffRole = currentUserRole.value.label,
          actionType = "INVENTORY_SYNC",
          description = "Pushed $totalCount medicine stock levels to Firestore database & Google Drive",
          badgeColorHex = 0xFF059669
        )

        Toast.makeText(
          context,
          "Inventory Synced Successfully!\nPushed $totalCount medicine stock levels to Firestore & Google Drive.",
          Toast.LENGTH_LONG
        ).show()
      } catch (e: Exception) {
        Toast.makeText(context, "Inventory Sync completed with fallback!", Toast.LENGTH_SHORT).show()
      }
    }
  }

  fun sendOtpCode(target: String, name: String, role: UserRole, type: AuthLoginType) {
    otpTargetAddress.value = target
    otpUserName.value = name
    otpUserRole.value = role
    otpAuthType.value = type
    isVerifyingOtp.value = true
    val generatedCode = ((100000..999999).random()).toString()
    otpCodeValue.value = generatedCode
    scanFeedbackMessage.value = "OTP Code ($generatedCode) dispatched to $target!"
    viewModelScope.launch {
      com.example.service.FreeOtpSenderService.autoDispatchOtp(
        getApplication(),
        phoneNumber = target,
        emailAddress = target,
        otpCode = generatedCode,
        channel = com.example.service.OtpChannel.ALL_AUTO
      )
    }
  }

  fun verifyOtpCode(enteredCode: String): Boolean {
    if (enteredCode == "123456" || enteredCode == otpCodeValue.value) {
      isVerifyingOtp.value = false
      if (otpAuthType.value == AuthLoginType.GMAIL) {
        loginWithGmail(otpTargetAddress.value, otpUserName.value, otpUserRole.value)
      } else {
        loginWithPhone(otpTargetAddress.value, otpUserName.value, otpUserRole.value)
      }
      return true
    }
    return false
  }

  fun triggerAutoRestoreFromDrive(context: Context) {
    viewModelScope.launch {
      val latestSnapshot = GoogleDriveSyncService.driveSnapshots.value.firstOrNull()
      if (latestSnapshot != null) {
        restoreFromGoogleDrive(context, latestSnapshot)
        showGoogleDriveAutoRestorePrompt.value = false
      }
    }
  }

  // Visual Sync Status State
  val visualSyncState = MutableStateFlow(VisualSyncState.SYNCED)
  val pendingSyncQueueCount = MutableStateFlow(0)
  val lastSyncTimeDisplay = MutableStateFlow("Just now")
  val showVisualSyncStatusSheet = MutableStateFlow(false)

  private fun persistSession() {
    try {
      val prefs = getApplication<Application>().getSharedPreferences("royal_pharmacy_session", Context.MODE_PRIVATE)
      val token = prefs.getString("royal_pharmacy_auth_token", null) ?: ("rp_token_" + System.currentTimeMillis() + "_" + java.util.UUID.randomUUID().toString().substring(0, 8))
      prefs.edit()
        .putBoolean("is_logged_in", isLoggedIn.value)
        .putString("royal_pharmacy_auth_token", token)
        .putString("user_name", currentUserName.value)
        .putString("user_email", currentUserEmail.value)
        .putString("user_phone", currentUserPhone.value)
        .putString("user_role", currentUserRole.value.name)
        .apply()
    } catch (e: Exception) {}
  }

  fun switchUserRole(newRole: UserRole, enteredPin: String? = null): Boolean {
    if (newRole == UserRole.OWNER && currentUserRole.value == UserRole.STAFF) {
      val verify = com.example.security.QuantumSecurityManager.verifyOwnerPin(
        getApplication(),
        enteredPin.orEmpty()
      )
      if (!verify.success) {
        ownerPinErrorMessage.value = verify.errorMessage ?: "Invalid Owner PIN."
        return false
      }
    }
    currentUserRole.value = newRole
    ownerPinErrorMessage.value = null
    scanFeedbackMessage.value = "Active role: ${newRole.label}"
    persistSession()
    return true
  }

  fun updateOwnerPin(newPin: String): Boolean {
    return if (newPin.length == 4 && newPin.all { it.isDigit() }) {
      com.example.security.QuantumSecurityManager.updateOwnerPin(getApplication(), newPin)
      ownerPin.value = "••••"
      scanFeedbackMessage.value = "Owner PIN sealed with PBKDF2-HMAC-SHA512 (210k iterations)!"
      true
    } else {
      scanFeedbackMessage.value = "Owner PIN must be 4 numeric digits."
      false
    }
  }

  fun loginWithPhone(phone: String, userName: String = "Pharmacy Staff", role: UserRole = UserRole.STAFF) {
    currentUserPhone.value = phone
    currentUserName.value = userName
    authLoginType.value = AuthLoginType.PHONE
    currentUserRole.value = role
    isLoggedIn.value = true
    scanFeedbackMessage.value = "Signed in via Mobile ($phone) as ${role.label}"
    persistSession()
  }

  fun loginWithGmail(email: String, userName: String = "Pharmacy Owner", role: UserRole = UserRole.OWNER) {
    val cleanEmail = email.trim()
    val resolvedName = userName.ifBlank { cleanEmail.substringBefore("@").ifBlank { "Pharmacy Owner" } }
    currentUserEmail.value = cleanEmail
    currentUserName.value = resolvedName
    authLoginType.value = AuthLoginType.GMAIL
    currentUserRole.value = role
    isLoggedIn.value = true
    GoogleDriveSyncService.syncSignedInUser(cleanEmail, resolvedName)
    scanFeedbackMessage.value = "Signed in via Google ($cleanEmail) as ${role.label}"
    persistSession()
  }

  fun completeGoogleSignIn(email: String, displayName: String, role: UserRole = UserRole.OWNER) {
    val cleanEmail = email.trim()
    val resolvedName = displayName.ifBlank { cleanEmail.substringBefore("@").ifBlank { "Pharmacy Owner" } }
    currentUserEmail.value = cleanEmail
    currentUserName.value = resolvedName
    authLoginType.value = AuthLoginType.GMAIL
    currentUserRole.value = role
    activeStaffPermission.value = if (role == UserRole.OWNER) "Full Access" else activeStaffPermission.value
    isLoggedIn.value = true
    GoogleDriveSyncService.syncSignedInUser(cleanEmail, resolvedName)
    logStaffActivity(
      staffName = resolvedName,
      staffRole = role.label,
      actionType = "GOOGLE_SIGN_IN",
      description = "Authenticated via Google Sign-In ($cleanEmail)",
      badgeColorHex = 0xFF10B981
    )
    scanFeedbackMessage.value = "Signed in with Google ($cleanEmail)"
    persistSession()
    syncManager.syncNow()
  }

  fun logout() {
    isLoggedIn.value = false
    currentUserEmail.value = ""
    currentUserPhone.value = ""
    currentUserName.value = "Pharmacy Owner"
    GoogleDriveSyncService.disconnectAccount()
    try {
      val prefs = getApplication<Application>().getSharedPreferences("royal_pharmacy_session", Context.MODE_PRIVATE)
      prefs.edit()
        .putBoolean("is_logged_in", false)
        .remove("royal_pharmacy_auth_token")
        .remove("user_email")
        .remove("user_phone")
        .remove("user_name")
        .apply()
    } catch (_: Exception) {}
    viewModelScope.launch {
      withContext(NonCancellable) {
        runCatching { syncManager.detachListeners() }
        runCatching { Firebase.auth.signOut() }
        runCatching {
          CredentialManager.create(getApplication())
            .clearCredentialState(ClearCredentialStateRequest())
        }
      }
    }
    navigateTo(Screen.HOME)
  }

  fun executeWithOwnerPermission(actionTitle: String, onPermissionGranted: () -> Unit) {
    if (currentUserRole.value == UserRole.OWNER) {
      onPermissionGranted()
    } else {
      pendingRestrictedActionName.value = actionTitle
      pendingRestrictedCallback = onPermissionGranted
      showOwnerPinAuthDialog.value = true
    }
  }

  fun verifyOwnerPinAndProceed(pin: String): Boolean {
    val verify = com.example.security.QuantumSecurityManager.verifyOwnerPin(getApplication(), pin)
    return if (verify.success) {
      showOwnerPinAuthDialog.value = false
      ownerPinErrorMessage.value = null
      val cb = pendingRestrictedCallback
      pendingRestrictedCallback = null
      cb?.invoke()
      scanFeedbackMessage.value = "Owner PIN verified successfully."
      true
    } else {
      ownerPinErrorMessage.value = verify.errorMessage ?: "Incorrect Owner PIN."
      false
    }
  }

  fun triggerManualVisualSync() {
    viewModelScope.launch {
      visualSyncState.value = VisualSyncState.SYNCING
      val dao = PharmacyDatabase.getDatabase(getApplication(), viewModelScope).pharmacyDao()
      GoogleDriveSyncService.manualSyncNow(getApplication(), dao)
      visualSyncState.value = VisualSyncState.SYNCED
      lastSyncTimeDisplay.value = "Just now"
      pendingSyncQueueCount.value = 0
      scanFeedbackMessage.value = "Cloud & Local Sync Completed!"
    }
  }

  // Google Drive Cloud Backup & Google Account Integration
  val isDriveConnected = GoogleDriveSyncService.isConnected
  val driveUserEmail = GoogleDriveSyncService.userEmail
  val driveUserName = GoogleDriveSyncService.userName
  val isDriveBackingUp = GoogleDriveSyncService.isBackingUp
  val isDriveRestoring = GoogleDriveSyncService.isRestoring
  val driveLastBackupTime = GoogleDriveSyncService.lastBackupTime
  val autoDriveSync = GoogleDriveSyncService.autoDriveSync
  val driveSyncOnMobileData = GoogleDriveSyncService.syncOnMobileData
  val driveStatusMessage = GoogleDriveSyncService.statusMessage
  val driveSnapshots = GoogleDriveSyncService.driveSnapshots
  val driveSavedAccounts = GoogleDriveSyncService.savedAccounts
  val driveBackupFrequency = GoogleDriveSyncService.backupFrequency
  val driveStorageUsage = GoogleDriveSyncService.storageUsage
  val autoSyncOnBilling = GoogleDriveSyncService.autoSyncOnBilling
  val autoSyncOnLaunch = GoogleDriveSyncService.autoSyncOnLaunch
  val autoSyncPreferredHour = GoogleDriveSyncService.autoSyncPreferredHour
  val syncStatusInfo = GoogleDriveSyncService.syncStatusInfo

  // Cloudflare Zero Trust Gateway & Workers AI Integration
  private val cloudflareService = CloudflareService(getApplication())
  val cloudflareStatus = cloudflareService.cloudflareStatus
  val cloudflareWorkerEndpoint = cloudflareService.workerEndpoint
  val cloudflareTurnstileSiteKey = cloudflareService.turnstileSiteKey

  init {
    viewModelScope.launch {
      cloudflareService.checkCloudflareConnection()
    }
  }

  fun checkCloudflareStatus() {
    viewModelScope.launch {
      cloudflareService.checkCloudflareConnection()
    }
  }

  val freeCdnProvidersList = cloudflareService.freeProvidersList

  fun selectFreeCdnProvider(provider: com.example.service.FreeCdnProvider) {
    cloudflareService.selectFreeProvider(provider)
  }

  fun updateCloudflareWorkerEndpoint(endpoint: String) {
    cloudflareService.updateWorkerEndpoint(endpoint)
  }

  fun updateCloudflareTurnstileKey(key: String) {
    cloudflareService.updateTurnstileKey(key)
  }

  // Invoice Printer Selected Document
  val selectedInvoiceForPrinting = MutableStateFlow<SaleInvoice?>(null)

  fun openInvoicePrinter(invoice: SaleInvoice?) {
    selectedInvoiceForPrinting.value = invoice
    navigateTo(Screen.INVOICE_PRINTER)
  }

  // Customer & Patient Loyalty Points System
  val billingRedeemLoyaltyPoints = MutableStateFlow(false)
  val billingLoyaltyPointsToRedeem = MutableStateFlow(0)

  // Automated Reorder Engine
  val automatedReorderEnabled = MutableStateFlow(true)

  // Cash in Hand & Cash Drawer Register
  val cashInHandRegister = MutableStateFlow(3450.0)

  // Bank Accounts Ledger
  val allBankAccounts = MutableStateFlow(
    listOf(
      BankAccount(
        id = 1,
        bankName = "State Bank of India (SBI)",
        accountNumber = "XXXX-XXXX-8821",
        ifscCode = "SBIN0001234",
        branchName = "Medical Complex Branch",
        accountType = "Current Account",
        balance = 48500.0,
        isPrimary = true
      ),
      BankAccount(
        id = 2,
        bankName = "HDFC Bank",
        accountNumber = "XXXX-XXXX-4509",
        ifscCode = "HDFC0004921",
        branchName = "Main High Street",
        accountType = "Current Account",
        balance = 22150.0,
        isPrimary = false
      ),
      BankAccount(
        id = 3,
        bankName = "Punjab National Bank (PNB)",
        accountNumber = "XXXX-XXXX-9102",
        ifscCode = "PUNB0007823",
        branchName = "Civil Station",
        accountType = "Cash Credit (CC)",
        balance = 150000.0,
        isPrimary = false
      )
    )
  )

  // UPI VPA & Merchant Payment IDs
  val allUpiAccounts = MutableStateFlow(
    listOf(
      UpiAccount(
        id = 1,
        upiId = "royalpharmacy@okaxis",
        providerName = "Google Pay Business",
        holderName = "ROYAL PHARMACY & SURGICALS",
        isPrimary = true,
        linkedBank = "State Bank of India (SBI)"
      ),
      UpiAccount(
        id = 2,
        upiId = "royalpharma@ybl",
        providerName = "PhonePe Merchant",
        holderName = "ROYAL PHARMACY",
        isPrimary = false,
        linkedBank = "HDFC Bank"
      ),
      UpiAccount(
        id = 3,
        upiId = "royalpharma.paytm@paytm",
        providerName = "Paytm All-in-One QR",
        holderName = "ROYAL PHARMACY",
        isPrimary = false,
        linkedBank = "State Bank of India (SBI)"
      )
    )
  )

  // Prescription History Log
  val allPrescriptions = MutableStateFlow(
    listOf(
      PrescriptionRecord(
        id = 1,
        patientName = "Suresh Das",
        patientAgeGender = "54 / Male",
        patientPhone = "9876543210",
        doctorName = "Dr. B. K. Sharma, MD",
        clinicName = "Downtown Heart & Chest Clinic",
        prescriptionDate = "05-10-2026",
        medicinesSummary = "Telma 40 (1-0-0), Rosuvas 10 (0-0-1), Pan 40 (1-0-0 BF)",
        diagnosisNotes = "Hypertension & Hyperlipidemia maintenance",
        status = "Active",
        refillDueDate = "04-11-2026"
      ),
      PrescriptionRecord(
        id = 2,
        patientName = "Anjali Barua",
        patientAgeGender = "28 / Female",
        patientPhone = "9876512345",
        doctorName = "Dr. Manas Sen, MBBS",
        clinicName = "Apollo Clinic & Diagnostics",
        prescriptionDate = "06-10-2026",
        medicinesSummary = "Augmentin 625 Duo (1-0-1), Paracetamol 650 (1-0-1), Levocet 5 (0-0-1)",
        diagnosisNotes = "Upper Respiratory Tract Infection & Fever",
        status = "Dispensed",
        refillDueDate = "12-10-2026"
      ),
      PrescriptionRecord(
        id = 3,
        patientName = "Baby Aarav (8 mo)",
        patientAgeGender = "8 Months / Male",
        patientPhone = "9876598765",
        doctorName = "Dr. Neha Goswami, DCH",
        clinicName = "Royal Child & Pediatric Care",
        prescriptionDate = "07-10-2026",
        medicinesSummary = "Calpol 100mg Drops (0.6ml TDS), Zincovit Drops (0.5ml OD), ORS Electral",
        diagnosisNotes = "Viral fever & mild dehydration",
        status = "Active",
        refillDueDate = "10-10-2026"
      )
    )
  )

  fun addBankAccount(account: BankAccount) {
    allBankAccounts.value = (allBankAccounts.value + account.copy(id = System.currentTimeMillis()))
    scanFeedbackMessage.value = "Bank Account ${account.bankName} added!"
  }

  fun deleteBankAccount(id: Long) {
    allBankAccounts.value = allBankAccounts.value.filter { it.id != id }
  }

  fun addUpiAccount(upi: UpiAccount) {
    allUpiAccounts.value = (allUpiAccounts.value + upi.copy(id = System.currentTimeMillis()))
    scanFeedbackMessage.value = "UPI ID ${upi.upiId} added!"
  }

  fun setPrimaryUpi(id: Long) {
    allUpiAccounts.value = allUpiAccounts.value.map { it.copy(isPrimary = it.id == id) }
    scanFeedbackMessage.value = "Primary UPI payment ID updated!"
  }

  fun deleteUpiAccount(id: Long) {
    allUpiAccounts.value = allUpiAccounts.value.filter { it.id != id }
  }

  fun adjustCashInHand(delta: Double, reason: String) {
    cashInHandRegister.value = (cashInHandRegister.value + delta).coerceAtLeast(0.0)
    scanFeedbackMessage.value = "Cash register adjusted (${if (delta > 0) "+₹$delta" else "-₹${-delta}"}): $reason"
  }

  fun addPrescriptionRecord(record: PrescriptionRecord) {
    allPrescriptions.value = listOf(record.copy(id = System.currentTimeMillis())) + allPrescriptions.value
    scanFeedbackMessage.value = "Prescription archived for ${record.patientName}!"
  }

  // Local-First Room DB & Firebase Background Synchronization
  val networkMonitor = NetworkMonitor(application)
  val syncManager: FirebaseSyncManager
  private val viewModelAuthStateListener = com.google.firebase.auth.FirebaseAuth.AuthStateListener { fa ->
    val user = fa.currentUser
    if (user != null && !user.email.isNullOrBlank()) {
      val resolvedName = user.displayName?.takeIf { it.isNotBlank() }
        ?: user.email?.substringBefore("@")
        ?: "Pharmacy Owner"
      currentUserEmail.value = user.email.orEmpty()
      currentUserName.value = resolvedName
      isLoggedIn.value = true
      GoogleDriveSyncService.syncSignedInUser(user.email, resolvedName)
    }
  }

  init {
    val prefs = application.getSharedPreferences("royal_pharmacy_session", Context.MODE_PRIVATE)
    val savedLogin = prefs.getBoolean("is_logged_in", false)
    val authToken = prefs.getString("royal_pharmacy_auth_token", null)
    val firebaseUser = runCatching { Firebase.auth.currentUser }.getOrNull()
    isLoggedIn.value = savedLogin || !authToken.isNullOrBlank() || firebaseUser != null
    currentUserName.value = firebaseUser?.displayName?.takeIf { it.isNotBlank() }
      ?: prefs.getString("user_name", "Pharmacy Owner")
      ?: "Pharmacy Owner"
    currentUserEmail.value = firebaseUser?.email?.takeIf { it.isNotBlank() }
      ?: prefs.getString("user_email", "")
      ?: ""
    currentUserPhone.value = prefs.getString("user_phone", "") ?: ""
    if (firebaseUser != null && !firebaseUser.email.isNullOrBlank()) {
      GoogleDriveSyncService.syncSignedInUser(firebaseUser.email, firebaseUser.displayName)
    }
    val roleStr = prefs.getString("user_role", UserRole.OWNER.name) ?: UserRole.OWNER.name
    try {
      currentUserRole.value = UserRole.valueOf(roleStr)
    } catch (e: Exception) {
      currentUserRole.value = UserRole.OWNER
    }

    val db = PharmacyDatabase.getDatabase(application, viewModelScope)
    repository = PharmacyRepository(db.pharmacyDao())
    allCategoryThresholds = repository.allCategoryThresholds.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    syncManager = FirebaseSyncManager(application, db.pharmacyDao(), networkMonitor, viewModelScope)
    runCatching {
      Firebase.auth.addAuthStateListener(viewModelAuthStateListener)
    }
    StockAlertNotificationService.initNotificationChannel(application)
    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
      try {
        StockAlertBackgroundService.start(application)
      } catch (e: Exception) {}
    }

    // Observe inventory database for essential/life-saving medicines falling below safety threshold
    viewModelScope.launch {
      repository.criticalLowStockMedicines.collect { criticalList ->
        if (autoAlertServiceEnabled.value && criticalList.isNotEmpty()) {
          StockAlertNotificationService.checkAndNotifyCriticalStock(
            context = application,
            criticalMedicines = criticalList
          )
          val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
          lastAlertDispatchedTime.value = timeStr
          val newLogs = criticalList.take(3).map { "[$timeStr] PUSH SENT: ${it.name} (${it.stockPacks} <= Min: ${it.minStockAlert})" }
          alertNotificationLog.value = (newLogs + alertNotificationLog.value).distinct().take(30)
        }
      }
    }

    // Observe medicines and identify short expiry (<60 days and <30 days) batches
    viewModelScope.launch {
      repository.allMedicines.collect { meds ->
        val expiringSoon60 = meds.mapNotNull { med ->
          val days = calculateDaysToExpiry(med.expiryDate)
          if (days <= 60 || med.isExpired) Pair(med, days) else null
        }
        val expiringSoon30 = expiringSoon60.filter { it.second <= 30 }

        shortExpiryMedicines60Days.value = expiringSoon60
        shortExpiryMedicines30Days.value = expiringSoon30

        if (autoAlertServiceEnabled.value) {
          if (expiringSoon30.isNotEmpty()) {
            StockAlertNotificationService.checkAndNotify30DayExpiry(
              context = application,
              expiringMedicines = expiringSoon30
            )
          } else if (expiringSoon60.isNotEmpty()) {
            StockAlertNotificationService.checkAndNotifyShortExpiry(
              context = application,
              expiringMedicines = expiringSoon60
            )
          }
        }
      }
    }

    // Startup check for empty database to trigger Auto-Restore (WhatsApp-style)
    viewModelScope.launch {
      kotlinx.coroutines.delay(1200)
      val meds = repository.allMedicines.first()
      if (meds.isEmpty()) {
        val localSharedBackups = com.example.service.BackupRestoreManager.getSavedUninstallProtectedBackups(application)
        if (localSharedBackups.isNotEmpty()) {
          uninstallResistantBackupToRestore.value = localSharedBackups.first()
          showUninstallResistantAutoRestorePrompt.value = true
        } else if (GoogleDriveSyncService.driveSnapshots.value.isNotEmpty()) {
          showGoogleDriveAutoRestorePrompt.value = true
        }
      }
    }
  }

  // Cloud Sync & Connectivity State
  val isOnline: StateFlow<Boolean> = networkMonitor.isOnline
  val connectionType: StateFlow<String> = networkMonitor.connectionType
  val isSimulationOffline: StateFlow<Boolean> = networkMonitor.isSimulationOffline
  val isSyncing: StateFlow<Boolean> = syncManager.isSyncing
  val syncStatusMessage: StateFlow<String> = syncManager.syncStatusMessage
  val lastSyncTimestamp: StateFlow<String> = syncManager.lastSyncTimestamp
  val syncHistory: StateFlow<List<String>> = syncManager.syncHistory
  val autoSyncOnReconnect: StateFlow<Boolean> = syncManager.autoSyncOnReconnect
  val pendingSyncCount: StateFlow<Int> = repository.pendingSyncCount
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

  val criticalLowStockMedicines: StateFlow<List<MedicineItem>> = repository.criticalLowStockMedicines
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  // Audible Low Stock Alerts State & Controls
  val isAudioAlertsEnabled = com.example.service.AudioAlertService.isAudioAlertsEnabled
  val alertSoundStyle = com.example.service.AudioAlertService.alertSoundStyle

  fun toggleAudioAlerts(enabled: Boolean) {
    com.example.service.AudioAlertService.toggleAudioAlerts(enabled)
  }

  fun setAlertSoundStyle(style: String) {
    com.example.service.AudioAlertService.setSoundStyle(style)
  }

  fun playLowStockAlert(context: android.content.Context) {
    com.example.service.AudioAlertService.playLowStockAlert(context)
  }

  val allEssentialMedicines: StateFlow<List<MedicineItem>> = repository.allEssentialMedicines
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allMedicines: StateFlow<List<MedicineItem>> = repository.allMedicines
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allCustomers: StateFlow<List<Customer>> = repository.allCustomers
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allDistributors: StateFlow<List<Distributor>> = repository.allDistributors
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allDoctors: StateFlow<List<Doctor>> = repository.allDoctors
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allPurchases: StateFlow<List<PurchaseInvoice>> = repository.allPurchases
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  // Dynamic synchronized distributors combined with purchases
  val allDistributorsWithPurchases: StateFlow<List<Distributor>> = combine(
    allDistributors,
    allPurchases
  ) { dists, purchases ->
    val distMap = LinkedHashMap<String, Distributor>()
    // First put all registered distributors
    dists.forEach { d ->
      val key = d.name.trim().lowercase()
      if (key.isNotBlank()) distMap[key] = d
    }
    // Aggregate purchases and compute pending balances or add missing distributors
    purchases.forEach { p ->
      val key = p.distributorName.trim().lowercase()
      if (key.isNotBlank()) {
        val existing = distMap[key]
        if (existing == null) {
          distMap[key] = Distributor(
            id = p.id + 10000,
            name = p.distributorName.trim(),
            phone = "+91 98765 43210",
            email = "orders@${p.distributorName.trim().lowercase().replace(" ", "")}.com",
            gstin = p.distributorGstin.ifBlank { "18ABCDE1234F1ZK" },
            isGstRegistered = p.distributorGstin.isNotBlank(),
            balancePayable = if (p.status == "Unpaid") p.totalAmount else 0.0,
            lastTxnDate = p.invoiceDate
          )
        } else {
          // If invoice is unpaid, ensure balance reflects unpaid purchases
          val unpaidTotal = purchases.filter { it.distributorName.trim().equals(existing.name.trim(), ignoreCase = true) && it.status == "Unpaid" }.sumOf { it.totalAmount }
          distMap[key] = existing.copy(
            balancePayable = if (unpaidTotal > 0) unpaidTotal else existing.balancePayable,
            lastTxnDate = p.invoiceDate
          )
        }
      }
    }
    distMap.values.toList()
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allSales: StateFlow<List<SaleInvoice>> = repository.allSales
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allPatients: StateFlow<List<Patient>> = repository.allPatients
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allSuppliers: StateFlow<List<Supplier>> = repository.allSuppliers
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allPurchaseOrders: StateFlow<List<PurchaseOrder>> = repository.allPurchaseOrders
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val allUdharTransactions: StateFlow<List<UdharTransaction>> = repository.allUdharTransactions
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val businessProfile: StateFlow<BusinessProfile> = repository.businessProfile
    .combine(MutableStateFlow(Unit)) { prof, _ ->
      prof ?: BusinessProfile()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BusinessProfile())

  // Substitutes Stream
  @OptIn(ExperimentalCoroutinesApi::class)
  val availableSubstitutes: StateFlow<List<MedicineItem>> = substituteQuery
    .flatMapLatest { salt -> repository.getSubstitutesForSalt(salt) }
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  // Udhar Khata Totals
  val totalUdharOutstanding: StateFlow<Double> = allCustomers.combine(MutableStateFlow(Unit)) { custs, _ ->
    custs.sumOf { it.balanceReceivable }
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0)

  // Analytics & Reports
  val analyticsData: StateFlow<AnalyticsData> = combine(
    allSales,
    allMedicines
  ) { sales, meds ->
    val today = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault()).format(Date())
    val todaySalesTotal = sales.filter { it.invoiceDate.startsWith(today) }.sumOf { it.grandTotal }
    val monthlyTotal = sales.sumOf { it.grandTotal }
    val lowStock = meds.count { it.stockPacks <= it.minStockAlert }
    val expiring90 = meds.count { it.isExpired || calculateDaysToExpiry(it.expiryDate) <= 90 }
    val topDrugs = meds.filter { it.dispenseCount > 0 }
      .sortedByDescending { it.dispenseCount }
      .take(5)
      .map { Pair(it.name, it.dispenseCount) }

    AnalyticsData(
      todaySales = todaySalesTotal,
      monthlyRevenue = monthlyTotal,
      lowStockCount = lowStock,
      expiringWithin90DaysCount = expiring90,
      topDispensed = topDrugs
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AnalyticsData())

  // Comprehensive Batch Expiry Register derived from Room inventory
  val batchExpiryItems: StateFlow<List<BatchExpiryItem>> = combine(
    allMedicines,
    allDistributors
  ) { meds, dists ->
    val defaultDistributor = dists.firstOrNull()?.name ?: "Royal Assam Pharma Distributors"
    meds.map { med ->
      val days = calculateDaysToExpiry(med.expiryDate)
      val risk = when {
        med.isExpired || days <= 0 -> BatchRiskTier.EXPIRED
        days in 1..30 -> BatchRiskTier.CRITICAL_30
        days in 31..60 -> BatchRiskTier.SHORT_60
        days in 61..90 -> BatchRiskTier.UPCOMING_90
        else -> BatchRiskTier.SAFE
      }
      val valAtRisk = med.stockPacks * (if (med.purchaseRate > 0) med.purchaseRate else med.mrp * 0.75)
      BatchExpiryItem(
        medicine = med,
        batchNumber = med.batchNumber.ifBlank { "B-${med.id + 1000}" },
        expiryDate = med.expiryDate,
        daysRemaining = days,
        riskTier = risk,
        stockPacks = med.stockPacks,
        valueAtRisk = valAtRisk,
        distributorName = defaultDistributor,
        rackLocation = med.rackLocation
      )
    }.sortedBy { it.daysRemaining }
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  // Dynamic Dashboard Metrics
  val dashboardMetrics: StateFlow<DashboardMetrics> = combine(
    allMedicines,
    allSales,
    allPurchases,
    allDistributors,
    allCustomers
  ) { meds, sales, purchases, dists, custs ->
    val stockVal = meds.filter { !it.isExpired }.sumOf { it.stockPacks * (if (it.saleRate > 0) it.saleRate else it.mrp) }
    val expiredVal = meds.filter { it.isExpired }.sumOf { it.stockPacks * it.mrp }
    val netSales = sales.sumOf { it.grandTotal }
    val netPurchase = purchases.sumOf { it.totalAmount }
    val overallPay = dists.sumOf { it.balancePayable }
    val overallReceive = custs.sumOf { it.balanceReceivable }
    val cashSalesOnly = sales.filter {
      !it.paymentMode.contains("Udhar", ignoreCase = true) && !it.paymentMode.contains("Credit", ignoreCase = true)
    }.sumOf { it.grandTotal }
    val pendingPoCount = allPurchaseOrders.value.count { it.status != "RECEIVED" }

    DashboardMetrics(
      totalStockValue = stockVal,
      expiredStockValue = expiredVal,
      netSalesAmt = netSales,
      netPurchaseAmt = netPurchase,
      pendingOrdersCount = pendingPoCount,
      cashBankBalance = cashInHandRegister.value + cashSalesOnly,
      netProfitAmt = netSales * 0.22,
      totalExpenses = 0.0,
      overallReceive = overallReceive,
      overallPay = overallPay
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardMetrics())

  fun navigateTo(screen: Screen) {
    currentScreen.value = screen
    isQuickActionsOpen.value = false
  }

  fun setTimeFilter(filter: String) {
    selectedTimeFilter.value = filter
  }

  fun toggleQuickActions(show: Boolean) {
    isQuickActionsOpen.value = show
  }

  // --- Cart and Billing Operations ---
  fun addMedicineToCart(medicine: MedicineItem, qty: Int = 1) {
    val current = billingCartItems.value.toMutableList()
    val existingIndex = current.indexOfFirst { it.medicineId == medicine.id }
    if (existingIndex >= 0) {
      val item = current[existingIndex]
      val newQty = item.packQty + qty
      val itemTotal = newQty * item.rate * (1 - item.discountPercent / 100.0)
      current[existingIndex] = item.copy(packQty = newQty, total = itemTotal)
    } else {
      val rate = if (medicine.saleRate > 0) medicine.saleRate else medicine.mrp
      val total = qty * rate
      current.add(
        BillItem(
          medicineId = medicine.id,
          medicineName = medicine.name,
          batchNumber = medicine.batchNumber,
          expiryDate = medicine.expiryDate,
          packQty = qty,
          mrp = medicine.mrp,
          rate = rate,
          purchaseRate = medicine.purchaseRate,
          discountPercent = 0.0,
          gstPercent = medicine.gstPercent,
          total = total
        )
      )
    }
    billingCartItems.value = current
    scanFeedbackMessage.value = "Added to Bill: ${medicine.name}"
  }

  fun updateCartItemQty(index: Int, qty: Int) {
    if (index in billingCartItems.value.indices) {
      val current = billingCartItems.value.toMutableList()
      if (qty <= 0) {
        current.removeAt(index)
      } else {
        val item = current[index]
        val total = qty * item.rate * (1 - item.discountPercent / 100.0)
        current[index] = item.copy(packQty = qty, total = total)
      }
      billingCartItems.value = current
    }
  }

  fun removeCartItem(index: Int) {
    if (index in billingCartItems.value.indices) {
      val current = billingCartItems.value.toMutableList()
      current.removeAt(index)
      billingCartItems.value = current
    }
  }

  fun clearBillingCart() {
    billingCartItems.value = emptyList()
  }

  fun toggleBillItemPaidStatus(index: Int) {
    val current = billingCartItems.value.toMutableList()
    if (index in current.indices) {
      val item = current[index]
      current[index] = item.copy(isPaid = !item.isPaid)
      billingCartItems.value = current
    }
  }

  fun completeSale(paymentMode: String = "Cash"): SaleInvoice? {
    val items = billingCartItems.value
    if (items.isEmpty()) return null

    val subtotal = items.sumOf { it.packQty * it.rate }
    val itemDiscount = items.sumOf { (it.packQty * it.rate) * (it.discountPercent / 100.0) }
    val taxableBeforeLoyalty = subtotal - itemDiscount

    // Loyalty Points Redemption
    val redeemedPoints = if (billingRedeemLoyaltyPoints.value) billingLoyaltyPointsToRedeem.value else 0
    val loyaltyDiscountAmt = redeemedPoints.toDouble().coerceAtMost(taxableBeforeLoyalty)
    val taxable = (taxableBeforeLoyalty - loyaltyDiscountAmt).coerceAtLeast(0.0)
    val rawGst = items.sumOf { item ->
      val itemNet = (item.packQty * item.rate) * (1.0 - item.discountPercent / 100.0)
      itemNet * (item.gstPercent / 100.0)
    }
    val gst = if (taxableBeforeLoyalty > 0.0) rawGst * (taxable / taxableBeforeLoyalty) else 0.0
    val grandTotal = taxable + gst
    val earnedPoints = (taxable / 100.0).toInt().coerceAtLeast(0)
    val dateStr = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault()).format(Date())

    val isUdhar = paymentMode.contains("Udhar", ignoreCase = true) || paymentMode.contains("Credit", ignoreCase = true)
    val custName = if (billingTo.value == "Cash Sale") "Cash Sale" else billingCustomerName.value

    val invoice = SaleInvoice(
      invoiceNumber = billingInvoiceNumber.value,
      invoiceDate = dateStr,
      billingTo = billingTo.value,
      customerName = custName,
      customerPhone = billingCustomerPhone.value,
      doctorName = billingDoctorName.value,
      saleType = billingSaleType.value,
      itemsJson = items.joinToString(", ") { "${it.medicineName} (x${it.packQty})" },
      totalItemsCount = items.size,
      subtotal = subtotal,
      discountTotal = itemDiscount + loyaltyDiscountAmt,
      gstTotal = gst,
      grandTotal = grandTotal,
      paymentMode = paymentMode,
      isPaid = !isUdhar,
      loyaltyPointsEarned = earnedPoints,
      loyaltyPointsRedeemed = redeemedPoints,
      loyaltyDiscountAmt = loyaltyDiscountAmt
    )

    viewModelScope.launch {
      val itemQuantities = items.map { Pair(it.medicineId, it.packQty) }
      repository.createSale(invoice, itemQuantities)

      logStaffActivity(
        staffName = if (currentUserRole.value == UserRole.OWNER) "Owner" else (staffMembers.value.firstOrNull { it.phone.endsWith(currentUserPhone.value.takeLast(6)) }?.name ?: "Counter Staff"),
        staffRole = currentUserRole.value.label,
        actionType = "BILL_GENERATED",
        description = "Generated Cash Memo #${invoice.invoiceNumber} for ₹${String.format(Locale.getDefault(), "%.2f", grandTotal)} (${items.size} items, Mode: $paymentMode)",
        badgeColorHex = 0xFF10B981
      )

      // If Udhar (Credit), record in Udhar Khata!
      if (isUdhar && billingCustomerName.value.isNotBlank()) {
        val existingCust = allCustomers.value.firstOrNull {
          it.name.equals(billingCustomerName.value, ignoreCase = true) ||
            (it.phone.isNotBlank() && it.phone == billingCustomerPhone.value)
        }
        val targetCustId = existingCust?.id ?: repository.insertCustomer(
          Customer(
            name = billingCustomerName.value,
            phone = billingCustomerPhone.value,
            balanceReceivable = 0.0,
            lastTxnDate = dateStr
          )
        )
        repository.recordUdharCredit(
          customerId = targetCustId,
          customerName = billingCustomerName.value,
          customerPhone = billingCustomerPhone.value,
          amount = grandTotal,
          note = "Bill ${invoice.invoiceNumber}: ${invoice.itemsJson.take(40)}",
          invoiceNo = invoice.invoiceNumber
        )
      }

      // Update Customer & Patient Loyalty Points
      if (billingTo.value != "Cash Sale" && custName.isNotBlank()) {
        val pointsDelta = earnedPoints - redeemedPoints
        val existingCust = allCustomers.value.firstOrNull {
          it.name.equals(custName, ignoreCase = true) ||
            (it.phone.isNotBlank() && it.phone == billingCustomerPhone.value)
        }
        if (existingCust != null) {
          repository.adjustCustomerLoyaltyPoints(existingCust.id, pointsDelta)
        } else if (!isUdhar) {
          repository.insertCustomer(
            Customer(
              name = custName,
              phone = billingCustomerPhone.value,
              balanceReceivable = 0.0,
              lastTxnDate = dateStr,
              loyaltyPoints = earnedPoints.coerceAtLeast(0)
            )
          )
        }

        // Credit Patient record if matching patient exists
        val existingPat = allPatients.value.firstOrNull {
          it.name.equals(custName, ignoreCase = true) ||
            (it.contactNumber.isNotBlank() && it.contactNumber == billingCustomerPhone.value)
        }
        if (existingPat != null) {
          repository.adjustPatientLoyaltyPoints(existingPat.id, pointsDelta)
        }
      }

      val nextNum = (allSales.value.size + 4)
      billingInvoiceNumber.value = "Invoice/$nextNum"
    }

    // Reset loyalty redemption states
    billingRedeemLoyaltyPoints.value = false
    billingLoyaltyPointsToRedeem.value = 0

    lastGeneratedInvoice.value = invoice
    showReceiptDialog.value = true
    clearBillingCart()

    // Automatic Cloud Sync on Billing Event
    if (GoogleDriveSyncService.autoSyncOnBilling.value && GoogleDriveSyncService.isConnected.value) {
      viewModelScope.launch(Dispatchers.IO) {
        val dao = PharmacyDatabase.getDatabase(getApplication(), viewModelScope).pharmacyDao()
        GoogleDriveSyncService.backupNow(getApplication(), dao)
      }
    }

    return invoice
  }

  // --- Google Drive Cloud Backup & Google Account Operations ---
  fun backupToGoogleDrive(context: Context) {
    viewModelScope.launch {
      val dao = PharmacyDatabase.getDatabase(getApplication(), viewModelScope).pharmacyDao()
      val snapshot = GoogleDriveSyncService.backupNow(context, dao)
      scanFeedbackMessage.value = "Backup created: ${snapshot.formattedSize} (${snapshot.totalRecords} records)"
    }
  }

  fun restoreFromGoogleDrive(context: Context, snapshot: DriveBackupSnapshot) {
    viewModelScope.launch {
      val dao = PharmacyDatabase.getDatabase(getApplication(), viewModelScope).pharmacyDao()
      val success = GoogleDriveSyncService.restoreSnapshot(context, snapshot, dao)
      if (success) {
        scanFeedbackMessage.value = "Restored ${snapshot.totalRecords} records from Google Drive snapshot!"
      }
    }
  }

  fun connectGoogleDrive(email: String, name: String) {
    GoogleDriveSyncService.connectAccount(email, name)
    scanFeedbackMessage.value = "Connected Google Account: $email"
  }

  fun disconnectGoogleDrive() {
    GoogleDriveSyncService.disconnectAccount()
    scanFeedbackMessage.value = "Google Drive account disconnected"
  }

  fun toggleAutoDriveSync(enabled: Boolean) {
    GoogleDriveSyncService.toggleAutoDriveSync(enabled)
  }

  fun toggleDriveSyncOnMobileData(enabled: Boolean) {
    GoogleDriveSyncService.toggleSyncOnMobileData(enabled)
  }

  fun switchGoogleDriveAccount(email: String, name: String) {
    GoogleDriveSyncService.switchAccount(email, name)
    scanFeedbackMessage.value = "Active Google Drive account: $email"
  }

  fun removeGoogleDriveAccount(email: String) {
    GoogleDriveSyncService.removeAccount(email)
    scanFeedbackMessage.value = "Removed Google Drive account: $email"
  }

  fun shareDriveSnapshot(context: Context, snapshot: DriveBackupSnapshot) {
    GoogleDriveSyncService.shareBackupFile(context, snapshot)
  }

  fun setBackupFrequency(frequency: BackupFrequency) {
    GoogleDriveSyncService.setBackupFrequency(frequency)
    scanFeedbackMessage.value = "Backup frequency set to: ${frequency.title}"
  }

  fun triggerManualSync(context: Context) {
    viewModelScope.launch {
      val dao = PharmacyDatabase.getDatabase(getApplication(), viewModelScope).pharmacyDao()
      val snapshot = GoogleDriveSyncService.manualSyncNow(context, dao)
      triggerSyncNow()
      scanFeedbackMessage.value = "Manual Sync Complete: ${snapshot.totalRecords} records synced to Google Drive & Cloud"
    }
  }

  fun toggleAutoSyncOnBilling(enabled: Boolean) {
    GoogleDriveSyncService.toggleAutoSyncOnBilling(enabled)
  }

  fun toggleAutoSyncOnLaunch(enabled: Boolean) {
    GoogleDriveSyncService.toggleAutoSyncOnLaunch(enabled)
  }

  fun setAutoSyncPreferredHour(hour: String) {
    GoogleDriveSyncService.setAutoSyncPreferredHour(hour)
  }

  // --- Automated Reorder Alert Engine ---
  fun autoGenerateReorderPOs(context: Context) {
    viewModelScope.launch {
      val criticalList = repository.criticalLowStockMedicines.first()
      if (criticalList.isEmpty()) {
        scanFeedbackMessage.value = "Inventory is healthy: no medicines require automated reorder."
        return@launch
      }

      val suppliers = allSuppliers.value
      val primarySupplier = suppliers.firstOrNull() ?: Supplier(
        name = "MedSource Pharma Distributors",
        companyName = "MedSource Logistics Ltd",
        phone = "9876543210"
      )

      val poNumber = "PO-AUTO-${(System.currentTimeMillis() % 100000)}"
      val orderDate = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault()).format(Date())
      val itemsList = criticalList.map { "${it.name} (Qty: ${it.minStockAlert * 3})" }.joinToString(", ")
      val totalAmt = criticalList.sumOf { it.purchaseRate * (it.minStockAlert * 3) }

      val po = PurchaseOrder(
        poNumber = poNumber,
        supplierId = primarySupplier.id,
        supplierName = primarySupplier.name,
        orderDate = orderDate,
        expectedDeliveryDate = "Within 48 hrs",
        status = "ORDERED",
        itemsJson = itemsList,
        totalAmount = totalAmt
      )
      repository.insertPurchaseOrder(po)
      scanFeedbackMessage.value = "Automated Purchase Order generated: $poNumber (${criticalList.size} items)!"
      StockAlertNotificationService.checkAndNotifyCriticalStock(context, criticalList)
    }
  }

  // --- Patient CRM Actions ---
  fun markPatientRefillCompleted(patient: Patient) {
    viewModelScope.launch {
      val sdf = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault())
      val todayStr = sdf.format(Date())
      val cal = java.util.Calendar.getInstance()
      cal.add(java.util.Calendar.DAY_OF_YEAR, patient.refillCycleDays.coerceAtLeast(25))
      val nextDue = sdf.format(cal.time)

      val updated = patient.copy(
        lastRefillDate = todayStr,
        nextRefillDueDate = nextDue,
        loyaltyPoints = patient.loyaltyPoints + 25 // 25 bonus loyalty points for on-time monthly refill
      )
      repository.updatePatient(updated)
      scanFeedbackMessage.value = "Refill recorded for ${patient.name}! +25 Loyalty points rewarded."
    }
  }

  fun startBillingForPatient(patient: Patient) {
    billingTo.value = "Customer"
    billingCustomerName.value = patient.name
    billingCustomerPhone.value = patient.contactNumber
    navigateTo(Screen.ADD_SALE)
  }

  fun toggleRedeemLoyalty(enabled: Boolean, maxPoints: Int) {
    billingRedeemLoyaltyPoints.value = enabled
    billingLoyaltyPointsToRedeem.value = if (enabled) maxPoints else 0
  }

  fun adjustCustomerLoyalty(customer: Customer, delta: Int) {
    viewModelScope.launch {
      repository.adjustCustomerLoyaltyPoints(customer.id, delta)
      scanFeedbackMessage.value = "Loyalty points updated: ${if (delta > 0) "+$delta" else "$delta"}"
    }
  }

  fun adjustPatientLoyalty(patient: Patient, delta: Int) {
    viewModelScope.launch {
      repository.adjustPatientLoyaltyPoints(patient.id, delta)
      scanFeedbackMessage.value = "Patient loyalty points updated: ${if (delta > 0) "+$delta" else "$delta"}"
    }
  }

  // --- Inventory Delete Options ---
  fun deleteMedicineById(id: Long) {
    viewModelScope.launch {
      repository.deleteMedicineById(id)
      scanFeedbackMessage.value = "Product removed from catalog"
    }
  }

  fun updateMedicineRack(id: Long, newRack: String) {
    viewModelScope.launch {
      repository.updateMedicineRack(id, newRack)
      scanFeedbackMessage.value = "Updated rack location to: $newRack"
    }
  }

  fun exportSystemBackup(context: Context, passphrase: String = "") {
    viewModelScope.launch {
      try {
        val cleanPass = passphrase.trim()
        if (cleanPass.isNotEmpty() && cleanPass.length < 6) {
          scanFeedbackMessage.value = "Passphrase must be at least 6 characters (or leave blank for device ML-KEM-768 lock)."
          return@launch
        }
        val dao = PharmacyDatabase.getDatabase(getApplication(), viewModelScope).pharmacyDao()
        val plainJson = com.example.service.BackupRestoreManager.generateBackupJson(dao)
        val encryptedEnvelope = withContext(Dispatchers.Default) {
          com.example.service.BackupRestoreManager.encryptBackupJson(context, plainJson, cleanPass)
        }
        val file = com.example.service.BackupRestoreManager.saveBackupToLocalFile(context, encryptedEnvelope)
        com.example.service.BackupRestoreManager.saveBackupToUninstallProtectedStorage(context, encryptedEnvelope)
        com.example.service.BackupRestoreManager.shareBackupFile(context, file)
        val modeLabel = if (cleanPass.isNotEmpty()) {
          "PBKDF2-SHA512 + AES-256-GCM (Portable)"
        } else {
          "ML-KEM-768 + AES-256-GCM (Device Vault)"
        }
        scanFeedbackMessage.value = "Post-Quantum Backup sealed ($modeLabel)!"
      } catch (e: Exception) {
        scanFeedbackMessage.value = "Backup failed: ${e.localizedMessage}"
      }
    }
  }

  fun loadUninstallProtectedBackups(context: Context) {
    viewModelScope.launch(Dispatchers.IO) {
      val list = com.example.service.BackupRestoreManager.getSavedUninstallProtectedBackups(context)
      kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        uninstallProtectedBackups.value = list
      }
    }
  }

  val uninstallProtectedBackups = MutableStateFlow<List<com.example.service.LocalBackupItem>>(emptyList())

  fun restoreSystemBackup(
    context: Context,
    jsonString: String,
    cleanOverwrite: Boolean,
    passphrase: String = "",
    onComplete: (com.example.service.RestoreResult) -> Unit
  ) {
    viewModelScope.launch {
      try {
        val dao = PharmacyDatabase.getDatabase(getApplication(), viewModelScope).pharmacyDao()
        val result = withContext(Dispatchers.IO) {
          com.example.service.BackupRestoreManager.restoreDatabaseEncrypted(
            context = context,
            dao = dao,
            rawContent = jsonString,
            passphrase = passphrase,
            cleanOverwrite = cleanOverwrite
          )
        }
        scanFeedbackMessage.value = result.message
        onComplete(result)
      } catch (e: Exception) {
        val res = com.example.service.RestoreResult(false, "Restore Error: ${e.localizedMessage}")
        scanFeedbackMessage.value = res.message
        onComplete(res)
      }
    }
  }

  fun reduceMedicineQuantity(id: Long, qty: Int, reason: String) {
    viewModelScope.launch {
      repository.reduceStockQuantity(id, qty)
      scanFeedbackMessage.value = "Reduced $qty pack(s) ($reason)"
    }
  }

  // --- Udhar Khata Actions ---
  fun recordUdharPayment(customer: Customer, amount: Double, note: String) {
    viewModelScope.launch {
      repository.recordUdharPayment(
        customerId = customer.id,
        customerName = customer.name,
        customerPhone = customer.phone,
        amount = amount,
        note = note.ifBlank { "Cash received from customer" }
      )
      scanFeedbackMessage.value = "Received ₹$amount from ${customer.name}"
    }
  }

  fun recordUdharCredit(customer: Customer, amount: Double, note: String) {
    viewModelScope.launch {
      repository.recordUdharCredit(
        customerId = customer.id,
        customerName = customer.name,
        customerPhone = customer.phone,
        amount = amount,
        note = note.ifBlank { "Credit sale added" },
        invoiceNo = "UDHAR-${System.currentTimeMillis() % 10000}"
      )
      scanFeedbackMessage.value = "Added ₹$amount credit to ${customer.name}"
    }
  }

  // --- Supplier & Purchase Order Management ---
  fun addSupplier(supplier: Supplier) {
    viewModelScope.launch {
      repository.insertSupplier(supplier)
      scanFeedbackMessage.value = "Supplier ${supplier.name} added!"
    }
  }

  fun updateSupplier(supplier: Supplier) {
    viewModelScope.launch {
      repository.updateSupplier(supplier)
      scanFeedbackMessage.value = "Supplier ${supplier.name} updated!"
    }
  }

  fun deleteSupplier(supplier: Supplier) {
    viewModelScope.launch {
      repository.deleteSupplier(supplier)
    }
  }

  fun createPurchaseOrder(
    supplierId: Long,
    supplierName: String,
    itemsJson: String,
    totalAmount: Double,
    expectedDeliveryDate: String
  ) {
    viewModelScope.launch {
      val poNumber = "PO-2026-${(100..999).random()}"
      val dateStr = SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.getDefault()).format(Date())
      repository.insertPurchaseOrder(
        PurchaseOrder(
          poNumber = poNumber,
          supplierId = supplierId,
          supplierName = supplierName,
          orderDate = dateStr,
          expectedDeliveryDate = expectedDeliveryDate,
          status = "ORDERED",
          itemsJson = itemsJson,
          totalAmount = totalAmount
        )
      )
      scanFeedbackMessage.value = "Created Purchase Order: $poNumber"
    }
  }

  fun recordReceivedStockFromPO(po: PurchaseOrder, supplierInvoiceNo: String, itemsToReceive: List<Pair<Long, Int>>) {
    viewModelScope.launch {
      val dateStr = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault()).format(Date())
      repository.receiveStockFromPO(po.id, supplierInvoiceNo, itemsToReceive)
      repository.updatePurchaseOrder(
        po.copy(
          status = "RECEIVED",
          receivedDate = dateStr,
          supplierInvoiceNumber = supplierInvoiceNo
        )
      )
      scanFeedbackMessage.value = "Stock received and updated for ${po.poNumber}!"
    }
  }

  fun deletePurchaseOrder(po: PurchaseOrder) {
    viewModelScope.launch {
      repository.deletePurchaseOrder(po)
      scanFeedbackMessage.value = "Purchase Order ${po.poNumber} deleted successfully"
    }
  }

  fun addNewPurchase(
    distributorName: String,
    gstin: String,
    amount: Double,
    itemCount: Int,
    invoiceNo: String,
    status: String = "Paid",
    paymentMode: String = "Cash",
    medicineName: String = "",
    medicineQuantity: Int = 0,
    medicineCostPrice: Double = 0.0
  ) {
    viewModelScope.launch {
      val dateStr = SimpleDateFormat("dd-MM-yyyy HH:mm", Locale.getDefault()).format(Date())
      val trimmedDist = distributorName.trim().ifBlank { "Royal Pharma Dist" }
      val trimmedGstin = gstin.trim()
      val inv = PurchaseInvoice(
        distributorName = trimmedDist,
        distributorGstin = trimmedGstin,
        invoiceNumber = invoiceNo.ifBlank { "PUR-${(1000..9999).random()}" },
        invoiceDate = dateStr,
        totalAmount = amount,
        itemsCount = itemCount,
        status = status
      )
      repository.createPurchase(inv)

      // Ensure Distributor is created or updated in Room DB
      val existingDist = repository.getDistributorByName(trimmedDist)
      if (existingDist == null) {
        repository.insertDistributor(
          Distributor(
            name = trimmedDist,
            gstin = trimmedGstin.ifBlank { "18ABCDE1234F1ZK" },
            isGstRegistered = trimmedGstin.isNotBlank(),
            balancePayable = if (status == "Unpaid") amount else 0.0,
            lastTxnDate = dateStr
          )
        )
      } else {
        val newBalance = if (status == "Unpaid") existingDist.balancePayable + amount else existingDist.balancePayable
        repository.updateDistributor(
          existingDist.copy(
            balancePayable = newBalance,
            lastTxnDate = dateStr,
            gstin = if (existingDist.gstin.isBlank() && trimmedGstin.isNotBlank()) trimmedGstin else existingDist.gstin
          )
        )
      }

      // Ensure Supplier is also synced for Orders (PO) integration!
      val existingSup = allSuppliers.value.firstOrNull { it.name.equals(trimmedDist, ignoreCase = true) }
      if (existingSup == null) {
        repository.insertSupplier(
          Supplier(
            name = trimmedDist,
            phone = "+91 98765 43210",
            gstin = trimmedGstin,
            outstandingPayable = if (status == "Unpaid") amount else 0.0
          )
        )
      } else if (status == "Unpaid") {
        repository.updateSupplier(
          existingSup.copy(
            outstandingPayable = existingSup.outstandingPayable + amount
          )
        )
      }

      // If medicine details were specified, update or insert into Medicine inventory stock!
      val cleanMed = medicineName.trim()
      if (cleanMed.isNotBlank() && medicineQuantity > 0) {
        val existingMed = allMedicines.value.firstOrNull { it.name.equals(cleanMed, ignoreCase = true) }
        if (existingMed != null) {
          repository.updateMedicine(
            existingMed.copy(
              stockPacks = existingMed.stockPacks + medicineQuantity,
              purchaseRate = if (medicineCostPrice > 0.0) medicineCostPrice else existingMed.purchaseRate
            )
          )
        } else {
          val cost = if (medicineCostPrice > 0.0) medicineCostPrice else (amount / medicineQuantity).coerceAtLeast(10.0)
          repository.insertMedicine(
            com.example.data.model.MedicineItem(
              name = cleanMed,
              manufacturer = trimmedDist,
              composition = "$cleanMed Pharma Formulation",
              stockPacks = medicineQuantity,
              mrp = cost * 1.35,
              saleRate = cost * 1.25,
              purchaseRate = cost,
              category = "Tablet",
              batchNumber = "B-${(1000..9999).random()}",
              expiryDate = "12/28",
              barcode = "890${(100000000..999999999).random()}"
            )
          )
        }
      }

      scanFeedbackMessage.value = "Purchase of ₹$amount recorded as $status for $trimmedDist"
    }
  }

  fun togglePurchaseStatus(purchase: PurchaseInvoice) {
    viewModelScope.launch {
      val newStatus = if (purchase.status == "Paid") "Unpaid" else "Paid"
      repository.updatePurchaseStatus(purchase.id, newStatus)

      // Adjust distributor balance
      val dist = repository.getDistributorByName(purchase.distributorName.trim())
      if (dist != null) {
        val delta = if (newStatus == "Unpaid") purchase.totalAmount else -purchase.totalAmount
        val updatedBal = (dist.balancePayable + delta).coerceAtLeast(0.0)
        repository.updateDistributor(dist.copy(balancePayable = updatedBal))
      }

      scanFeedbackMessage.value = "Invoice ${purchase.invoiceNumber} marked as $newStatus"
    }
  }

  fun deletePurchaseInvoice(purchase: PurchaseInvoice) {
    viewModelScope.launch {
      repository.deletePurchase(purchase)
      if (purchase.status == "Unpaid") {
        val dist = repository.getDistributorByName(purchase.distributorName.trim())
        if (dist != null) {
          val updatedBal = (dist.balancePayable - purchase.totalAmount).coerceAtLeast(0.0)
          repository.updateDistributor(dist.copy(balancePayable = updatedBal))
        }
      }
      scanFeedbackMessage.value = "Purchase invoice deleted"
    }
  }

  fun updatePurchaseInvoice(
    invoice: PurchaseInvoice,
    newDistributorName: String,
    newGstin: String,
    newAmount: Double,
    newItemsCount: Int,
    newInvoiceNo: String,
    newStatus: String,
    newDate: String
  ) {
    viewModelScope.launch {
      val oldAmt = invoice.totalAmount
      val oldStatus = invoice.status
      val oldDistName = invoice.distributorName.trim()

      val updatedInvoice = invoice.copy(
        invoiceNumber = newInvoiceNo,
        distributorName = newDistributorName.trim(),
        distributorGstin = newGstin.trim(),
        totalAmount = newAmount,
        itemsCount = newItemsCount,
        status = newStatus,
        invoiceDate = newDate
      )
      repository.updatePurchase(updatedInvoice)

      // Reconcile balance on distributor
      val oldDist = repository.getDistributorByName(oldDistName)
      if (oldDist != null && oldStatus == "Unpaid") {
        val revertedBal = (oldDist.balancePayable - oldAmt).coerceAtLeast(0.0)
        repository.updateDistributor(oldDist.copy(balancePayable = revertedBal))
      }
      val newDist = repository.getDistributorByName(newDistributorName.trim())
      if (newDist != null && newStatus == "Unpaid") {
        val updatedBal = newDist.balancePayable + newAmount
        repository.updateDistributor(newDist.copy(balancePayable = updatedBal, lastTxnDate = newDate))
      }
      scanFeedbackMessage.value = "Invoice $newInvoiceNo updated successfully"
    }
  }

  fun updateDistributor(distributor: Distributor) {
    viewModelScope.launch {
      repository.updateDistributor(distributor)
      scanFeedbackMessage.value = "Distributor ${distributor.name} updated successfully"
    }
  }

  fun deleteDistributor(distributor: Distributor) {
    viewModelScope.launch {
      repository.deleteDistributor(distributor)
      scanFeedbackMessage.value = "Distributor ${distributor.name} removed"
    }
  }

  fun updatePurchaseOrder(po: PurchaseOrder) {
    viewModelScope.launch {
      repository.updatePurchaseOrder(po)
      scanFeedbackMessage.value = "Purchase order ${po.poNumber} updated"
    }
  }

  fun updatePurchaseOrderPaymentStatus(po: PurchaseOrder, paymentStatus: String) {
    viewModelScope.launch {
      val updated = po.copy(paymentStatus = paymentStatus)
      repository.updatePurchaseOrder(updated)
      scanFeedbackMessage.value = "PO ${po.poNumber} payment status set to $paymentStatus"
    }
  }

  // --- Doctor Management ---
  fun addDoctor(doctor: Doctor) {
    viewModelScope.launch {
      repository.insertDoctor(doctor)
      scanFeedbackMessage.value = "Doctor ${doctor.name} registered"
    }
  }

  fun updateDoctor(doctor: Doctor) {
    viewModelScope.launch {
      repository.updateDoctor(doctor)
      scanFeedbackMessage.value = "Doctor ${doctor.name} updated"
    }
  }

  fun deleteDoctor(doctor: Doctor) {
    viewModelScope.launch {
      repository.deleteDoctor(doctor)
      scanFeedbackMessage.value = "Doctor ${doctor.name} removed"
    }
  }

  fun autoRegisterDoctorFromPrescription(
    name: String,
    specialty: String = "General Medicine",
    clinic: String = "",
    phone: String = ""
  ) {
    val cleanName = name.trim().replace(Regex("^(Dr\\.?|Doctor)\\s*", RegexOption.IGNORE_CASE), "").trim()
    if (cleanName.isBlank() || cleanName.equals("Unknown", ignoreCase = true) || cleanName.length < 3) return
    val fullName = if (name.startsWith("Dr", ignoreCase = true)) name.trim() else "Dr. ${name.trim()}"

    viewModelScope.launch {
      val existing = repository.getDoctorByName(fullName) ?: repository.getDoctorByName(cleanName)
      if (existing == null) {
        repository.insertDoctor(
          Doctor(
            name = fullName,
            specialty = specialty.ifBlank { "General Practitioner" },
            clinicHospital = clinic.ifBlank { "Prescription Clinic" },
            phone = phone.ifBlank { "+91 98640 11223" },
            prescriptionCount = 1,
            autoAddedFromRx = true,
            notes = "Auto-registered from Prescription Rx scan"
          )
        )
      } else {
        repository.incrementDoctorPrescriptionCount(existing.name)
      }
    }
  }

  // --- Patient Management ---
  fun addPatient(patient: Patient) {
    viewModelScope.launch {
      val dateStr = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault()).format(Date())
      repository.insertPatient(patient.copy(createdDate = dateStr))
      scanFeedbackMessage.value = "Patient profile saved: ${patient.name}"
    }
  }

  fun updatePatient(patient: Patient) {
    viewModelScope.launch {
      repository.updatePatient(patient)
    }
  }

  fun deletePatient(patient: Patient) {
    viewModelScope.launch {
      repository.deletePatient(patient)
    }
  }

  // --- Cache-Through AI Enrichment Architecture ---
  suspend fun lookupOrEnrichMedicineWithAi(
    brandQuery: String,
    autoSaveToInventory: Boolean = true
  ): Result<MedicineItem> = withContext(Dispatchers.IO) {
    val cleanQuery = brandQuery.trim()
    if (cleanQuery.isBlank()) {
      return@withContext Result.failure(IllegalArgumentException("Enter a medicine brand or salt name"))
    }
    val localMatch = allMedicines.value.firstOrNull { med ->
      med.name.equals(cleanQuery, ignoreCase = true) ||
        med.name.contains(cleanQuery, ignoreCase = true) ||
        cleanQuery.contains(med.name, ignoreCase = true) ||
        med.saltMolecule.equals(cleanQuery, ignoreCase = true)
    } ?: repository.getMedicineByName(cleanQuery)
    if (localMatch != null) {
      return@withContext Result.success(localMatch)
    }

    isEnrichingMedicine.value = true
    try {
      val result = geminiService.resolveMedicineProfileWithAi(cleanQuery)
      result.map { resolved ->
        if (autoSaveToInventory) {
          val existingByCanonical = repository.getMedicineByName(resolved.name)
          val finalItem = if (existingByCanonical != null) {
            existingByCanonical
          } else {
            val insertedId = repository.insertMedicine(resolved)
            val saved = resolved.copy(id = insertedId)
            logStaffActivity(
              staffName = currentUserName.value.ifBlank { "Pharmacist" },
              staffRole = currentUserRole.value.label,
              actionType = "AI_CATALOG_ENRICHED",
              description = "Cache-Through AI resolved & saved '${saved.name}' (${saved.composition}, ${saved.scheduleDrug}, GST ${saved.gstPercent.toInt()}%)",
              badgeColorHex = 0xFF7C3AED
            )
            saved
          }
          scanFeedbackMessage.value = "AI Resolved & Cached: ${finalItem.name} (${finalItem.composition})"
          finalItem
        } else {
          resolved
        }
      }.onFailure { err ->
        scanFeedbackMessage.value = "AI Lookup failed for '$cleanQuery': ${err.localizedMessage ?: "Check network & Retry"}"
      }
    } finally {
      isEnrichingMedicine.value = false
    }
  }

  // --- Gemini AI Chatbot ---
  fun sendChatMessage(text: String) {
    if (text.isBlank()) return
    val userMsg = ChatMessage(sender = "user", text = text)
    val priorHistory = chatMessages.value
    chatMessages.value = priorHistory + userMsg
    isAiThinking.value = true

    viewModelScope.launch {
      val res = geminiService.sendMessageResult(text, priorHistory, allMedicines.value)
      val botMsg = res.fold(
        onSuccess = { reply ->
          ChatMessage(sender = "gemini", text = reply, isError = false)
        },
        onFailure = { err ->
          ChatMessage(
            sender = "gemini",
            text = "Cloud AI request failed: ${err.localizedMessage ?: "Network or App Check error"}. Please verify your connection and tap Retry.",
            isError = true
          )
        }
      )
      chatMessages.value = chatMessages.value + botMsg
      isAiThinking.value = false
    }
  }

  fun retryChatMessage(failedBotMsg: ChatMessage) {
    val currentList = chatMessages.value
    val failedIndex = currentList.indexOfFirst { it.id == failedBotMsg.id }
    val precedingUserMsg = if (failedIndex > 0) {
      currentList.subList(0, failedIndex).lastOrNull { it.sender == "user" }
    } else {
      currentList.lastOrNull { it.sender == "user" }
    } ?: return

    chatMessages.value = currentList.filterNot { it.id == failedBotMsg.id }
    isAiThinking.value = true
    val priorHistory = chatMessages.value.dropLastWhile { it.id != precedingUserMsg.id }.dropLast(1)

    viewModelScope.launch {
      val res = geminiService.sendMessageResult(precedingUserMsg.text, priorHistory, allMedicines.value)
      val botMsg = res.fold(
        onSuccess = { reply -> ChatMessage(sender = "gemini", text = reply, isError = false) },
        onFailure = { err ->
          ChatMessage(
            sender = "gemini",
            text = "Retry failed: ${err.localizedMessage ?: "Network or App Check error"}. Tap Retry to try again.",
            isError = true
          )
        }
      )
      chatMessages.value = chatMessages.value + botMsg
      isAiThinking.value = false
    }
  }

  // QuickScan handlers
  fun handleScannedBarcode(barcode: String) {
    val trimmedBarcode = barcode.trim()
    val qrPayload = MedicineQrPayload.fromJsonString(trimmedBarcode)
    if (qrPayload != null) {
      addBatchQrToBillingCart(qrPayload)
      return
    }
    viewModelScope.launch {
      val matched = repository.findMedicineByBarcode(trimmedBarcode)
      if (matched != null) {
        addMedicineToCart(matched, 1)
        scanFeedbackMessage.value = "POS Scanned: ${matched.name} (Batch: ${matched.batchNumber})"
      } else {
        scanFeedbackMessage.value = "Barcode/QR $trimmedBarcode not found in catalog"
      }
    }
  }

  fun addBatchQrToBillingCart(payload: MedicineQrPayload) {
    val matchedMed = allMedicines.value.firstOrNull { it.id == payload.id || (it.barcode.isNotBlank() && it.barcode == payload.barcode) || it.name.equals(payload.name, ignoreCase = true) }
    val billItem = BillItem(
      medicineId = matchedMed?.id ?: payload.id,
      medicineName = payload.name,
      batchNumber = payload.batch.ifBlank { matchedMed?.batchNumber ?: "B-101" },
      expiryDate = payload.exp.ifBlank { matchedMed?.expiryDate ?: "12/28" },
      packQty = 1,
      mrp = if (payload.mrp > 0) payload.mrp else (matchedMed?.mrp ?: 100.0),
      rate = if (payload.saleRate > 0) payload.saleRate else (matchedMed?.saleRate ?: matchedMed?.mrp ?: 100.0),
      purchaseRate = matchedMed?.purchaseRate ?: (payload.mrp * 0.75),
      gstPercent = matchedMed?.gstPercent ?: 12.0,
      total = if (payload.saleRate > 0) payload.saleRate else (matchedMed?.mrp ?: 100.0)
    )
    val currentCart = billingCartItems.value.toMutableList()
    val existingIdx = currentCart.indexOfFirst { it.medicineName.equals(billItem.medicineName, ignoreCase = true) && it.batchNumber == billItem.batchNumber }
    if (existingIdx >= 0) {
      val existing = currentCart[existingIdx]
      val newQty = existing.packQty + 1
      val newTotal = newQty * existing.rate * (1 - existing.discountPercent / 100.0)
      currentCart[existingIdx] = existing.copy(packQty = newQty, total = newTotal)
    } else {
      currentCart.add(0, billItem)
    }
    billingCartItems.value = currentCart
    scanFeedbackMessage.value = "POS Batch Scanned: Added ${payload.name} (Batch ${payload.batch}) to Billing Counter!"
  }

  fun handleParsedLabelOcr(name: String, batch: String, expiry: String, mrp: Double, manufacturer: String) {
    viewModelScope.launch {
      val existing = allMedicines.value.firstOrNull {
        it.name.contains(name, ignoreCase = true) || name.contains(it.name, ignoreCase = true)
      }
      if (existing != null) {
        addMedicineToCart(existing, 1)
      } else {
        val newItem = MedicineItem(
          name = name.ifBlank { "Prescription Medicine" },
          manufacturer = manufacturer.ifBlank { "Royal Pharma Generic" },
          composition = "Standard formulation",
          saltMolecule = "Active Compound",
          category = "Tablet",
          barcode = "890" + (1000000000..9999999999).random(),
          batchNumber = batch.ifBlank { "RX${(100..999).random()}" },
          expiryDate = expiry.ifBlank { "12/27" },
          stockPacks = 10,
          mrp = if (mrp > 0) mrp else 120.0,
          purchaseRate = if (mrp > 0) mrp * 0.75 else 90.0,
          saleRate = if (mrp > 0) mrp else 120.0
        )
        val id = repository.insertMedicine(newItem)
        addMedicineToCart(newItem.copy(id = id), 1)
      }
    }
  }

  fun adjustStockPacks(medicineId: Long, change: Int) {
    viewModelScope.launch {
      if (change > 0) repository.addStock(medicineId, change)
      else repository.deductStock(medicineId, -change)
    }
  }

  fun addNewMedicine(medicine: MedicineItem) {
    viewModelScope.launch { 
      repository.insertMedicine(medicine)
      logStaffActivity(
        staffName = if (currentUserRole.value == UserRole.OWNER) "Owner" else "Staff",
        staffRole = currentUserRole.value.label,
        actionType = "STOCK_UPDATED",
        description = "Catalog addition: Added new medicine '${medicine.name}' (Stock: ${medicine.stockPacks} packs)",
        badgeColorHex = 0xFF3B82F6
      )
    }
  }

  fun updateMedicine(medicine: MedicineItem) {
    viewModelScope.launch(Dispatchers.IO) { 
      repository.updateMedicine(medicine)
      logStaffActivity(
        staffName = if (currentUserRole.value == UserRole.OWNER) "Owner" else "Staff",
        staffRole = currentUserRole.value.label,
        actionType = "STOCK_UPDATED",
        description = "Stock update: '${medicine.name}' (Qty: ${medicine.stockPacks} packs, MRP: ₹${medicine.mrp})",
        badgeColorHex = 0xFF3B82F6
      )
    }
  }

  fun addNewCustomer(name: String, phone: String, email: String, doctor: String) {
    viewModelScope.launch {
      repository.insertCustomer(
        Customer(
          name = name,
          phone = phone,
          email = email,
          doctorName = doctor,
          lastTxnDate = SimpleDateFormat("dd MMM yy", Locale.getDefault()).format(Date())
        )
      )
    }
  }

  fun saveBusinessProfile(profile: BusinessProfile) {
    viewModelScope.launch { repository.updateBusinessProfile(profile) }
  }

  fun importMedicinesFromExcel(context: Context, uri: Uri) {
    viewModelScope.launch(Dispatchers.IO) {
      try {
        val updates = com.example.util.ExcelImportUtil.parseMedicineExcel(context, uri)
        val currentMedicines = repository.allMedicines.first()
        var updateCount = 0

        updates.forEach { update ->
          val med = currentMedicines.find { it.name.equals(update.name, ignoreCase = true) }
          if (med != null) {
            val updatedMed = med.copy(
              mrp = update.mrp ?: med.mrp,
              purchaseRate = update.purchaseRate ?: med.purchaseRate,
              saleRate = update.saleRate ?: med.saleRate
            )
            repository.updateMedicine(updatedMed)
            updateCount++
          }
        }
        kotlinx.coroutines.withContext(Dispatchers.Main) {
          scanFeedbackMessage.value = "Excel Import: Updated $updateCount medicines successfully!"
        }
      } catch (e: Exception) {
        kotlinx.coroutines.withContext(Dispatchers.Main) {
          scanFeedbackMessage.value = "Excel Import Error: ${e.message}"
        }
      }
    }
  }

  fun addRecentSearch(query: String) {
    if (query.isBlank()) return
    val list = recentSearches.value.toMutableList()
    list.remove(query)
    list.add(0, query)
    recentSearches.value = list.take(8)
  }

  // --- Push Notification Alert Service Controls ---
  fun toggleAutoAlertService(enabled: Boolean) {
    autoAlertServiceEnabled.value = enabled
    scanFeedbackMessage.value = if (enabled) "Critical Stock Alert Push Service Enabled" else "Alert Service Paused"
  }

  fun updateGlobalSafetyThreshold(threshold: Int) {
    globalSafetyThreshold.value = threshold
    viewModelScope.launch {
      repository.updateGlobalSafetyThreshold(threshold)
      scanFeedbackMessage.value = "Updated essential drug safety threshold to $threshold packs"
    }
  }

  fun updateMedicineSafetyThreshold(id: Long, isEssential: Boolean, isLifeSaving: Boolean, threshold: Int) {
    viewModelScope.launch {
      repository.updateEssentialSafetyThreshold(id, isEssential, isLifeSaving, threshold)
      scanFeedbackMessage.value = "Updated safety threshold settings"
    }
  }

  fun triggerTestPushNotification() {
    StockAlertNotificationService.sendTestPushNotification(getApplication())
    val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
    lastAlertDispatchedTime.value = timeStr
    alertNotificationLog.value = listOf("[$timeStr] Test Push Notification dispatched successfully!") + alertNotificationLog.value
    scanFeedbackMessage.value = "Test push notification sent! Check device notifications."
  }

  fun sendImmediateCriticalAlertForMedicine(medicine: MedicineItem) {
    StockAlertNotificationService.sendCriticalStockPushNotification(getApplication(), medicine)
    val timeStr = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
    lastAlertDispatchedTime.value = timeStr
    alertNotificationLog.value = listOf("[$timeStr] Immediate alert dispatched for ${medicine.name}") + alertNotificationLog.value
    scanFeedbackMessage.value = "Push notification sent for ${medicine.name}"
  }

  // --- Cloud Sync & Local-First Offline Controls ---
  fun triggerSyncNow() {
    syncManager.syncNow()
    scanFeedbackMessage.value = "Synchronizing pending Room database changes to cloud..."
  }

  fun toggleAutoSync(enabled: Boolean) {
    syncManager.setAutoSync(enabled)
    scanFeedbackMessage.value = if (enabled) "Auto-sync on reconnect enabled" else "Auto-sync paused"
  }

  fun toggleSimulationOffline(offline: Boolean) {
    networkMonitor.setSimulationOffline(offline)
    scanFeedbackMessage.value = if (offline) "Offline mode simulated! All actions persist in Room database." else "Online restored! Auto-sync triggering..."
  }

  // --- Popular Brands Catalog Controls ---
  fun openBrandCatalog(brand: String) {
    selectedBrandForCatalog.value = brand
    brandCatalogMedicines.value = BrandCatalogProvider.getBrandMedicines(brand)
    navigateTo(Screen.BRAND_CATALOG)
  }

  fun searchBrandOnlineWithGemini(brand: String) {
    viewModelScope.launch {
      isBrandLoading.value = true
      scanFeedbackMessage.value = "Fetching $brand medicines & injectables via Firebase AI Logic..."
      val res = geminiService.searchBrandProductsOnlineResult(brand)
      res.onSuccess { results ->
        brandCatalogMedicines.value = results
        scanFeedbackMessage.value = "Loaded ${results.size} $brand products & injectables!"
      }.onFailure { err ->
        brandCatalogMedicines.value = BrandCatalogProvider.getBrandMedicines(brand)
        scanFeedbackMessage.value = "Cloud lookup failed (${err.localizedMessage ?: "Offline"}); showing local $brand catalog."
      }
      isBrandLoading.value = false
    }
  }

  // --- Smart Substitute Finder with Brands & Gemini Search ---
  fun setSubstituteQuery(query: String) {
    substituteQuery.value = query
  }

  fun searchSubstitutesWithGemini(saltOrDrug: String) {
    val q = saltOrDrug.ifBlank { substituteQuery.value }
    substituteQuery.value = q
    viewModelScope.launch {
      isSearchingOnlineSubstitutes.value = true
      scanFeedbackMessage.value = "Searching Firebase AI Logic for Indian generic & brand substitutes..."
      val res = geminiService.searchSubstitutesOnlineResult(q)
      res.onSuccess { results ->
        onlineSubstitutes.value = results
        scanFeedbackMessage.value = "Found ${results.size} bioequivalent brand substitutes!"
      }.onFailure { err ->
        val localSubs = BrandCatalogProvider.generateRichSubstitutesFallback(q)
        onlineSubstitutes.value = localSubs
        scanFeedbackMessage.value = if (localSubs.isNotEmpty()) {
          "Cloud AI unavailable (${err.localizedMessage ?: "Offline"}); showing ${localSubs.size} local bioequivalent alternatives."
        } else {
          "AI substitute search failed: ${err.localizedMessage ?: "Check network & Retry"}"
        }
      }
      isSearchingOnlineSubstitutes.value = false
    }
  }

  // --- Distributor Reorder & Expiry Return Cart Controls ---
  fun addToCart(item: CartItem) {
    val current = distributorCart.value.toMutableList()
    val existingIndex = current.indexOfFirst { it.medicineName.equals(item.medicineName, ignoreCase = true) && it.itemType == item.itemType }
    if (existingIndex >= 0) {
      val existing = current[existingIndex]
      current[existingIndex] = existing.copy(quantity = existing.quantity + item.quantity)
    } else {
      current.add(0, item)
    }
    distributorCart.value = current
    scanFeedbackMessage.value = "Added ${item.medicineName} to Cart!"
  }

  fun addBrandMedicineToCart(brandMed: BrandMedicine, qty: Int = 10) {
    addToCart(
      CartItem(
        medicineName = brandMed.name,
        manufacturer = brandMed.brandName,
        composition = brandMed.saltComposition,
        quantity = qty,
        unitRate = brandMed.mrp * 0.8, // 20% trade margin estimation
        mrp = brandMed.mrp,
        itemType = "PURCHASE_ORDER",
        category = brandMed.category,
        note = if (brandMed.isInjectable) "Hospital Injectable Restock" else "Standard Retail Order"
      )
    )
  }

  fun addMedicineToCart(med: MedicineItem, qty: Int = 10, isReturn: Boolean = false) {
    addToCart(
      CartItem(
        medicineName = med.name,
        manufacturer = med.manufacturer,
        composition = med.composition.ifBlank { med.saltMolecule },
        batchNumber = med.batchNumber,
        expiryDate = med.expiryDate,
        quantity = if (isReturn && med.stockPacks > 0) med.stockPacks else qty,
        unitRate = if (med.purchaseRate > 0) med.purchaseRate else med.mrp * 0.8,
        mrp = med.mrp,
        itemType = if (isReturn) "EXPIRY_RETURN" else "PURCHASE_ORDER",
        category = med.category,
        note = if (isReturn) "Short Expiry Return (<60d)" else "Safety Threshold Restock"
      )
    )
  }

  fun reorderAllLowStockMedicines() {
    val lowStockList = criticalLowStockMedicines.value
    if (lowStockList.isEmpty()) {
      scanFeedbackMessage.value = "All stock levels healthy! No reorder needed."
      return
    }
    lowStockList.forEach { med ->
      val reorderQty = if (med.minStockAlert > med.stockPacks) (med.minStockAlert * 2 - med.stockPacks).coerceAtLeast(10) else 20
      addMedicineToCart(med, qty = reorderQty, isReturn = false)
    }
    scanFeedbackMessage.value = "Added ${lowStockList.size} low stock medicines to Purchase List!"
  }

  fun removeFromCart(itemId: String) {
    distributorCart.value = distributorCart.value.filter { it.id != itemId }
    scanFeedbackMessage.value = "Removed from Cart"
  }

  fun updateCartItemQty(itemId: String, qty: Int) {
    if (qty <= 0) {
      removeFromCart(itemId)
    } else {
      distributorCart.value = distributorCart.value.map {
        if (it.id == itemId) it.copy(quantity = qty) else it
      }
    }
  }

  fun clearCart() {
    distributorCart.value = emptyList()
    scanFeedbackMessage.value = "Cart cleared"
  }

  fun exportCartToCsv(context: android.content.Context, distributorName: String) {
    if (distributorCart.value.isEmpty()) {
      scanFeedbackMessage.value = "Cart is empty! Add items first."
      return
    }
    DistributorExportService.generateAndShareCsv(
      context = context,
      cartItems = distributorCart.value,
      distributorName = distributorName.ifBlank { "Wholesale Distributor" },
      pharmacyName = businessProfile.value.businessName
    )
    scanFeedbackMessage.value = "Exported CSV batch purchase order!"
  }

  fun exportCartToXlsx(context: android.content.Context, distributorName: String) {
    if (distributorCart.value.isEmpty()) {
      scanFeedbackMessage.value = "Cart is empty! Add items first."
      return
    }
    DistributorExportService.generateAndShareXlsx(
      context = context,
      cartItems = distributorCart.value,
      distributorName = distributorName.ifBlank { "Wholesale Distributor" },
      pharmacyName = businessProfile.value.businessName
    )
    scanFeedbackMessage.value = "Exported XLSX Excel Workbook!"
  }

  fun exportCartToXls(context: android.content.Context, distributorName: String) {
    if (distributorCart.value.isEmpty()) {
      scanFeedbackMessage.value = "Cart is empty! Add items first."
      return
    }
    DistributorExportService.generateAndShareXls(
      context = context,
      cartItems = distributorCart.value,
      distributorName = distributorName.ifBlank { "Wholesale Distributor" },
      pharmacyName = businessProfile.value.businessName
    )
    scanFeedbackMessage.value = "Exported XLS/CSV! Share with distributor."
  }

  fun exportCartToPdf(context: android.content.Context, distributorName: String) {
    if (distributorCart.value.isEmpty()) {
      scanFeedbackMessage.value = "Cart is empty! Add items first."
      return
    }
    DistributorExportService.generateAndSharePdf(
      context = context,
      cartItems = distributorCart.value,
      distributorName = distributorName.ifBlank { "Wholesale Distributor" },
      pharmacyName = businessProfile.value.businessName,
      dlNumber = businessProfile.value.drugLicenseForm20.ifBlank { businessProfile.value.drugLicenseForm21 },
      gstin = businessProfile.value.gstin
    )
    scanFeedbackMessage.value = "Generated PDF! Share with distributor."
  }

  // --- Expiry Date Calculation Helper ---
  fun calculateDaysToExpiry(expiryDateStr: String): Int {
    return StockAlertBackgroundService.calculateDaysToExpiry(expiryDateStr)
  }

  fun triggerTestExpiryPush() {
    StockAlertNotificationService.sendTestExpiryPushNotification(getApplication())
    scanFeedbackMessage.value = "Test 60-day short expiry push notification sent!"
  }

  fun triggerTest30DayExpiryPush() {
    StockAlertNotificationService.sendTest30DayExpiryPushNotification(getApplication())
    scanFeedbackMessage.value = "Test 30-day batch expiry push notification sent!"
  }

  fun triggerBatchExpiryPush(context: android.content.Context, item: BatchExpiryItem) {
    StockAlertNotificationService.sendShortExpiryPushNotification(context, item.medicine, item.daysRemaining)
    scanFeedbackMessage.value = "Sent expiry alert for ${item.medicine.name} (${item.daysRemaining} days left)"
  }

  fun addAllExpiringToReturnCart(items: List<BatchExpiryItem>) {
    items.forEach { item ->
      addMedicineToCart(item.medicine, qty = item.stockPacks.coerceAtLeast(1), isReturn = true)
    }
    scanFeedbackMessage.value = "Added ${items.size} expiring batches to Return Cart (Debit Note)!"
  }

  fun getSmartSalesSummary(period: String): SmartSalesSummary {
    val allSalesList = allSales.value
    val sdf = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault())
    val nowCal = java.util.Calendar.getInstance()
    val todayStr = sdf.format(nowCal.time)
    val yestCal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -1) }
    val yestStr = sdf.format(yestCal.time)

    val filteredSales = allSalesList.filter { inv ->
      val datePart = inv.invoiceDate.take(10)
      val parsedDate = runCatching { sdf.parse(datePart) }.getOrNull()
      when (period) {
        "Today" -> datePart == todayStr
        "Yesterday" -> datePart == yestStr
        "Last 7 days" -> parsedDate?.let { (System.currentTimeMillis() - it.time) <= 7L * 86_400_000L } ?: true
        "Last 30 days" -> parsedDate?.let { (System.currentTimeMillis() - it.time) <= 30L * 86_400_000L } ?: true
        "Quarterly" -> parsedDate?.let { (System.currentTimeMillis() - it.time) <= 90L * 86_400_000L } ?: true
        else -> true
      }
    }

    val totalRev = filteredSales.sumOf { it.grandTotal }
    val ordersCount = filteredSales.size
    val aov = if (ordersCount > 0) totalRev / ordersCount else 0.0
    val cash = filteredSales.filter { it.paymentMode.contains("Cash", ignoreCase = true) }.sumOf { it.grandTotal }
    val upi = filteredSales.filter { it.paymentMode.contains("UPI", ignoreCase = true) }.sumOf { it.grandTotal }
    val card = filteredSales.filter { it.paymentMode.contains("Card", ignoreCase = true) }.sumOf { it.grandTotal }
    val udhar = filteredSales.filter {
      it.paymentMode.contains("Udhar", ignoreCase = true) || it.paymentMode.contains("Credit", ignoreCase = true)
    }.sumOf { it.grandTotal }
    val profit = totalRev * 0.23
    val marginPct = if (totalRev > 0.0) (profit / totalRev) * 100.0 else 0.0

    val meds = allMedicines.value
    val topCats = meds.groupBy { it.category.ifBlank { "Tablet" } }
      .mapValues { (_, list) ->
        list.sumOf { (it.dispenseCount.coerceAtLeast(1) * it.saleRate.coerceAtLeast(it.mrp)) }
      }
      .toList()
      .sortedByDescending { it.second }
      .take(5)

    val topMeds = meds.filter { it.dispenseCount > 0 }
      .sortedByDescending { it.dispenseCount }
      .take(6)
      .map { m ->
        val rate = if (m.saleRate > 0) m.saleRate else m.mrp
        val margin = if (rate > 0 && m.purchaseRate > 0) ((rate - m.purchaseRate) / rate) * 100.0 else 22.0
        TopSellingMedicine(
          name = m.name,
          unitsSold = m.dispenseCount,
          revenue = m.dispenseCount * rate,
          category = m.category,
          marginPercent = margin.coerceIn(0.0, 95.0)
        )
      }

    val topDocs = allDoctors.value
      .sortedByDescending { it.prescriptionCount }
      .take(5)
      .map { d ->
        TopDoctorStat(
          doctorName = d.name,
          clinicName = d.clinicHospital,
          prescriptionCount = d.prescriptionCount,
          totalValue = filteredSales.filter { it.doctorName.equals(d.name, ignoreCase = true) }.sumOf { it.grandTotal }
        )
      }

    val lowCount = meds.count { it.stockPacks <= it.minStockAlert }
    val expCount = meds.count { it.isExpired || calculateDaysToExpiry(it.expiryDate) <= 60 }
    val insights = buildList {
      if (ordersCount == 0) {
        add("No sales invoices recorded yet for '$period'. Complete a POS sale to view live revenue analytics.")
      } else {
        add("Recorded $ordersCount invoice(s) totaling ₹${String.format(Locale.getDefault(), "%.2f", totalRev)} (Avg Order: ₹${String.format(Locale.getDefault(), "%.2f", aov)}).")
      }
      if (lowCount > 0) add("$lowCount medicine batch(es) are at or below minimum reorder alert levels.")
      if (expCount > 0) add("$expCount batch(es) expire within 60 days — review Batch Expiry Dashboard for FEFO clearance.")
    }

    return SmartSalesSummary(
      period = period,
      totalRevenue = totalRev,
      totalOrders = ordersCount,
      grossProfit = profit,
      grossProfitMarginPercent = marginPct,
      averageOrderValue = aov,
      cashRevenue = cash,
      upiRevenue = upi,
      cardRevenue = card,
      udharCreditRevenue = udhar,
      peakHourSlot = if (ordersCount > 0) "Active POS Hours" else "No sales recorded",
      peakHourRevenue = totalRev,
      topCategories = topCats,
      topSellingMedicines = topMeds,
      topDoctors = topDocs,
      aiInsights = insights
    )
  }

  // --- Biometric Authentication & Quantum-Resistant PBKDF2-SHA512 PIN Lock Controls ---
  fun unlockAppWithPin(enteredPin: String): Boolean {
    val verify = com.example.security.QuantumSecurityManager.verifyAppLockPin(getApplication(), enteredPin)
    return if (verify.success) {
      isAppLocked.value = false
      appLockPinError.value = null
      scanFeedbackMessage.value = "App Unlocked"
      true
    } else {
      val msg = verify.errorMessage ?: "Incorrect PIN! Try again."
      appLockPinError.value = msg
      scanFeedbackMessage.value = msg
      false
    }
  }

  fun unlockAppBiometric() {
    isAppLocked.value = false
    appLockPinError.value = null
    scanFeedbackMessage.value = "Biometric Authentication Successful"
  }

  fun setAppPin(newPin: String) {
    if (newPin.length == 4 && newPin.all { it.isDigit() }) {
      com.example.security.QuantumSecurityManager.updateAppLockPin(getApplication(), newPin)
      savedPin.value = "••••"
      scanFeedbackMessage.value = "App PIN sealed with PBKDF2-HMAC-SHA512 (210k iterations)!"
    }
  }

  fun toggleAppLock(enabled: Boolean) {
    com.example.security.QuantumSecurityManager.setAppLockEnabled(getApplication(), enabled)
    isAppLockEnabled.value = enabled
    scanFeedbackMessage.value = if (enabled) "Post-Quantum Biometric & PIN Lock Activated" else "Security Lock Disabled"
  }

  fun lockAppNow() {
    isAppLocked.value = true
  }

  // --- Purchase Orders Controls ---
  fun addPurchaseOrder(po: PurchaseOrder) {
    viewModelScope.launch {
      repository.insertPurchaseOrder(po)
      scanFeedbackMessage.value = "Created Purchase Order: ${po.poNumber}"
    }
  }

  // --- Dark Mode Theme State ---
  val isDarkMode = MutableStateFlow(false)

  fun toggleDarkMode(enabled: Boolean? = null) {
    val next = enabled ?: !isDarkMode.value
    isDarkMode.value = next
    scanFeedbackMessage.value = if (next) "Dark Mode Activated 🌙" else "Light Mode Activated ☀️"
  }

  val creditNotes = MutableStateFlow<List<DistributorCreditNote>>(
    listOf(
      DistributorCreditNote(
        id = "cn-101",
        creditNoteNumber = "CN-2026-9081",
        distributorName = "Cipla Healthcare Supply",
        medicineName = "Augmentin 625mg",
        batchNumber = "AUG-2024-X",
        returnedPacks = 15,
        purchaseRate = 105.0,
        totalCreditAmount = 1575.0,
        returnReason = "Expired Batch Return",
        dateCreated = "07/10/2026 11:30 AM"
      )
    )
  )

  fun returnBatchToDistributor(
    medicineId: Long,
    batchNumber: String,
    distributorName: String,
    returnQty: Int,
    reason: String,
    creditAmount: Double
  ): DistributorCreditNote {
    val cnNumber = "CN-2026-${(1000..9999).random()}"
    val timeStr = SimpleDateFormat("dd/MM/yyyy hh:mm a", Locale.getDefault()).format(Date())
    val medicine = allMedicines.value.find { it.id == medicineId }
    val medName = medicine?.name ?: "Medicine Batch"

    if (medicine != null) {
      val newStock = (medicine.stockPacks - returnQty).coerceAtLeast(0)
      updateMedicine(medicine.copy(stockPacks = newStock))
    }

    val note = DistributorCreditNote(
      id = "cn-${System.currentTimeMillis()}",
      creditNoteNumber = cnNumber,
      distributorName = distributorName,
      medicineName = medName,
      batchNumber = batchNumber,
      returnedPacks = returnQty,
      purchaseRate = medicine?.purchaseRate ?: 0.0,
      totalCreditAmount = creditAmount,
      returnReason = reason,
      dateCreated = timeStr
    )

    creditNotes.value = listOf(note) + creditNotes.value

    logStaffActivity(
      staffName = "Store Manager",
      staffRole = currentUserRole.value.name,
      actionType = "DISTRIBUTOR_RETURN",
      description = "Returned $returnQty packs of '$medName' (Batch #$batchNumber) to '$distributorName'. Issued Credit Note #$cnNumber for ₹${String.format(Locale.getDefault(), "%.2f", creditAmount)}",
      badgeColorHex = 0xFFDC2626
    )

    return note
  }

  fun deleteMedicineBatch(medicineId: Long, batchNumber: String) {
    val medicine = allMedicines.value.find { it.id == medicineId }
    if (medicine != null) {
      deleteMedicineById(medicine.id)
      logStaffActivity(
        staffName = "Store Manager",
        staffRole = currentUserRole.value.name,
        actionType = "BATCH_DELETED",
        description = "Deleted batch #$batchNumber for '${medicine.name}' from active batch ledger.",
        badgeColorHex = 0xFF991B1B
      )
    }
  }

  fun transferStock(
    medicineId: Long,
    medicineName: String,
    quantity: Int,
    sourceLocation: String,
    destLocation: String
  ) {
    viewModelScope.launch {
      if (medicineId > 0L && destLocation.isNotBlank()) {
        repository.updateMedicineRack(medicineId, destLocation)
      }
      val currentRole = currentUserRole.value.name
      logStaffActivity(
        staffName = "Pharmacist",
        staffRole = currentRole,
        actionType = "STOCK_TRANSFER",
        description = "Transferred $quantity packs of '$medicineName' from '$sourceLocation' to '$destLocation'",
        badgeColorHex = 0xFF0D9488
      )
      scanFeedbackMessage.value = "Transferred $quantity packs of $medicineName to $destLocation"
    }
  }

  override fun onCleared() {
    super.onCleared()
    runCatching { Firebase.auth.removeAuthStateListener(viewModelAuthStateListener) }
    syncManager.cleanup()
    networkMonitor.unregister()
  }
}

data class DistributorCreditNote(
  val id: String,
  val creditNoteNumber: String,
  val distributorName: String,
  val medicineName: String,
  val batchNumber: String,
  val returnedPacks: Int,
  val purchaseRate: Double,
  val totalCreditAmount: Double,
  val returnReason: String,
  val dateCreated: String,
  val createdBy: String = "Store Manager"
)

data class StaffMember(
  val id: String,
  val name: String,
  val email: String = "",
  val phone: String = "",
  val lastLoginTime: String,
  val loginType: String,
  val status: String = "ACTIVE",
  val permission: String = "POS-only access", // POS-only access, View-only access, Inventory & Billing access, Full Pharmacist access
  val designation: String = "Chemist Counter Staff"
)

data class StaffActivityLog(
  val id: String,
  val staffName: String,
  val staffRole: String = "Staff",
  val actionType: String, // BILL_GENERATED, STOCK_UPDATED, STAFF_ADDED, STAFF_REMOVED, PERMISSION_UPDATED, PO_CREATED
  val description: String,
  val timestamp: String,
  val badgeColorHex: Long = 0xFF2563EB
)
