package com.example.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf

enum class AppLanguage(val code: String) {
    VI("vi"),
    EN("en")
}

interface AppStrings {
    val language: AppLanguage
    // Nav
    val navDownloads: String
    val navBrowser: String
    val navSettings: String
    // Filters & Sources
    val filterAll: String
    val filterActive: String
    val filterCompleted: String
    val filterPaused: String
    val filterFailed: String
    val sortLabel: String
    val sortNewest: String
    val sortStatus: String
    val sortName: String
    val sortSize: String
    val catAll: String
    val catVideo: String
    val catAudio: String
    val catArchive: String
    val catDocument: String
    val catApk: String
    val catImage: String
    val catOther: String
    val srcManual: String
    val srcInternalBrowser: String
    val srcBrowserSniffer: String
    val srcExternalBrowser: String
    val srcClipboard: String
    // Downloads Screen
    val activeRunning: String
    val completedCountLabel: String
    val defaultThreadsShort: String
    val pauseAll: String
    val resumeAll: String
    val clearCompleted: String
    val searchHint: String
    val clearSearchDesc: String
    val searchDesc: String
    val clipboardDetectedTitle: String
    val downloadShort: String
    val dismissDesc: String
    val threadsWord: String
    val pauseDesc: String
    val resumeDesc: String
    val retryDesc: String
    val openFileDesc: String
    val etaRemainingPrefix: String
    val statusConnecting: String
    val statusQueued: String
    val statusPausedHint: String
    val statusCompletedSaved: String
    val statusFailed: String
    val emptyTitle: String
    val emptySubtitle: String
    val enterLink: String
    val openBrowser: String
    val addLinkFabDesc: String
    // Add Download Sheet
    val multiThreadTitle: String
    val closeDesc: String
    val urlLabel: String
    val pasteLinkDesc: String
    val checkLinkDesc: String
    val probingServer: String
    val probeErrorPrefix: String
    val probeErrorHint: String
    val sizePrefix: String
    val sizeAutoOnStart: String
    val rangeSupportedMsg: String
    val singleThreadOrUncheckedMsg: String
    val saveFileNameLabel: String
    val parallelThreadsLabel: String
    val cancel: String
    val startDownloadNow: String
    // Detail Sheet
    val sourceLinkLabel: String
    val copyUrlDesc: String
    val currentSpeedLabel: String
    val etaLabel: String
    val multiThreadInfoLabel: String
    val rangeSupportedShort: String
    val singleThreadShort: String
    val formatLabel: String
    val errorLabel: String
    val perThreadDetailsTitle: String
    val threadPrefix: String
    val openFile: String
    val shareFile: String
    val pauseDownload: String
    val resumeMultiThread: String
    val deleteLocalFile: String
    val deleteBtn: String
    // Incoming Chooser
    val linkFromPrefix: String
    val chooseActionTitle: String
    val openInDownloadBrowserTitle: String
    val openInDownloadBrowserSubtitle: String
    val directMultiThreadTitle: String
    val directMultiThreadSubtitle: String
    val recommendedBadge: String
    // Media Quality Sheet
    val optionsWord: String
    val chooseQualityTitle: String
    val rescanPage: String
    val clearList: String
    val noMediaDetectedTitle: String
    val noMediaDetectedHint: String
    val customizeThreadsDesc: String
    val durationLabel: String
    val qualityLabelTitle: String
    val sizeLabelTitle: String
    val unknownShort: String
    val audioOnlyLabel: String
    val extractAudioBadge: String
    val filterMediaAll: String
    val filterMediaVideo: String
    val filterMediaAudio: String
    val audioOnlyCardHint: String
    // Browser Screen
    val browserHomeTitle: String
    val browserUrlHint: String
    val bookmarkAddDesc: String
    val backDesc: String
    val forwardDesc: String
    val stopDesc: String
    val reloadDesc: String
    val scanMedia: String
    val downloadMediaBtn: String
    val browserBannerTitle: String
    val browserBannerSubtitle: String
    val quickAccessTitle: String
    val deleteBookmarkDesc: String
    // Settings Screen
    val settingsTitle: String
    val engineSectionTitle: String
    val defaultThreadsPerFile: String
    val maxConcurrentDownloads: String
    val filesUnit: String
    val linkCatchingSectionTitle: String
    val clipboardSwitchTitle: String
    val clipboardSwitchSubtitle: String
    val snifferSwitchTitle: String
    val snifferSwitchSubtitle: String
    val externalBrowserTitle: String
    val externalBrowserSubtitle: String
    val openDefaultLinkSettings: String
    val networkThemeLangTitle: String
    val wifiOnlyTitle: String
    val wifiOnlySubtitle: String
    val themeLabel: String
    val themeSystem: String
    val themeDarkAmoled: String
    val themeLight: String
    val languageLabel: String
    val langVietnamese: String
    val langEnglish: String
    val backgroundBatteryTitle: String
    val batteryExemptedDesc: String
    val batteryRestrictedDesc: String
    val requestBatteryExemptionBtn: String
    val batteryExemptedBtn: String
    val aboutSectionTitle: String
    val writtenByHoiclub: String
    val contactInfoLabel: String
    val copyEmailDesc: String
    val sendMailBtn: String
    val mailSubject: String
    // Battery Dialog
    val batteryDialogTitle: String
    val batteryDialogBody: String
    val allowNow: String
    val laterBtn: String
    // ViewModel Messages
    val msgDownloadAdded: String
    val msgDownloadCompleted: String
    val msgDownloadFailed: String
    val msgBookmarkSaved: String
    val msgInvalidUrl: String
    val msgEnterValidHttpUrl: String
    val msgEmailCopied: String
    val msgUrlCopied: String
    val msgYoutubeExtracting: String
    val msgYoutubeExtractFailed: String
    // Ad Blocker
    val adBlockSwitchTitle: String
    val adBlockSwitchSubtitle: String
    val adBlockOnDesc: String
    val adBlockOffDesc: String
    val adBlockEnabledMsg: String
    val adBlockDisabledMsg: String
    val adsBlockedBadge: String
    // Browser History
    val historyBtnDesc: String
    val historySheetTitle: String
    val historySearchHint: String
    val historyClearAll: String
    val historyClearConfirmTitle: String
    val historyClearConfirmBody: String
    val historyEmptyTitle: String
    val historyEmptyHint: String
    val historyDeleteEntryDesc: String
    val historyClearedMsg: String
    val recentHistoryTitle: String
    // Refresh & Replace Link
    val refreshLinkBtn: String
    val replaceLinkBtn: String
    val replaceLinkDialogTitle: String
    val newUrlLabel: String
    val keepProgressLabel: String
    val keepProgressHint: String
    val openSourcePageCaptureBtn: String
    val applyReplacementBtn: String
    val recaptureBannerPrefix: String
    val msgRefreshingLink: String
    val msgLinkRefreshedResumed: String
    val msgLinkRefreshNeedManual: String
    val msgLinkReplacedResumed: String
    val msgLinkReplaceFailed: String
    // App Updates (GitHub Releases)
    val updateSectionTitle: String
    val currentVersionPrefix: String
    val updateSourceLabel: String
    val checkForUpdateBtn: String
    val checkingUpdate: String
    val upToDateMsg: String
    val updateAvailableTitle: String
    val newVersionLabel: String
    val releaseNotesLabel: String
    val noReleaseNotes: String
    val downloadAndInstallBtn: String
    val downloadingUpdate: String
    val readyToInstallTitle: String
    val readyToInstallMsg: String
    val installNowBtn: String
    val installPermissionNeededMsg: String
    val noReleaseYetTitle: String
    val noReleaseYetMsg: String
    val openReleasesPageBtn: String
    val updateErrorTitle: String
    val updateErrorPrefix: String
    val retryBtn: String
    // Storage Location
    val storageSectionTitle: String
    val storageCurrentPathLabel: String
    val storageCurrentHint: String
    val storageModeSubfolder: String
    val storageModeDownloadsRoot: String
    val storageModeCustom: String
    val storagePickFolderBtn: String
    val storageOpenFolderBtn: String
    val storageInternalLabel: String
    val msgStorageUpdated: String
    val msgOpenFolderFailed: String
    // Rename File
    val renameFileBtn: String
    val renameDialogTitle: String
    val renameFileLabel: String
    val renameConfirmBtn: String
    val msgFileRenamed: String
    val msgRenameFailed: String
    // Speed Limit
    val speedLimitTitle: String
    val speedLimitUnlimited: String
    val speedLimitActiveBadge: String
    // Request Context & Quality Details
    val requestContextLabel: String
    val mp4OutputBadge: String
    val bitrateLabelTitle: String
    val suggestedFileLabel: String
    // Media Verification Badges
    val verifiedMediaBadge: String
    val verifyingMediaStatus: String
    val filteredJunkBadge: String
    val encryptedAes128Badge: String
    val drmUnsupportedBadge: String
    val shortClipBadge: String
}

object ViAppStrings : AppStrings {
    override val language = AppLanguage.VI
    override val navDownloads = "Tải xuống"
    override val navBrowser = "Trình duyệt"
    override val navSettings = "Cài đặt"
    override val filterAll = "Tất cả"
    override val filterActive = "Đang tải"
    override val filterCompleted = "Hoàn tất"
    override val filterPaused = "Tạm dừng"
    override val filterFailed = "Lỗi"
    override val sortLabel = "Sắp xếp"
    override val sortNewest = "Mới nhất"
    override val sortStatus = "Theo trạng thái"
    override val sortName = "Tên tệp (A-Z)"
    override val sortSize = "Dung lượng"
    override val catAll = "Tất cả"
    override val catVideo = "Video"
    override val catAudio = "Âm thanh"
    override val catArchive = "Tệp nén"
    override val catDocument = "Tài liệu"
    override val catApk = "Ứng dụng APK"
    override val catImage = "Hình ảnh"
    override val catOther = "Khác"
    override val srcManual = "Nhập thủ công"
    override val srcInternalBrowser = "Trình duyệt tích hợp"
    override val srcBrowserSniffer = "Nhận diện Media từ Web"
    override val srcExternalBrowser = "Trình duyệt ngoài / Chia sẻ"
    override val srcClipboard = "Bộ nhớ tạm (Clipboard)"
    override val activeRunning = "đang chạy"
    override val completedCountLabel = "hoàn tất"
    override val defaultThreadsShort = "luồng mặc định"
    override val pauseAll = "Dừng tất cả"
    override val resumeAll = "Tiếp tục tất cả"
    override val clearCompleted = "Xóa lịch sử xong"
    override val searchHint = "Tìm kiếm tên tệp hoặc URL..."
    override val clearSearchDesc = "Xóa tìm kiếm"
    override val searchDesc = "Tìm kiếm"
    override val clipboardDetectedTitle = "Phát hiện link trong bộ nhớ tạm"
    override val downloadShort = "Tải"
    override val dismissDesc = "Bỏ qua"
    override val threadsWord = "luồng"
    override val pauseDesc = "Tạm dừng"
    override val resumeDesc = "Tiếp tục"
    override val retryDesc = "Thử lại"
    override val openFileDesc = "Mở tệp"
    override val etaRemainingPrefix = "Còn"
    override val statusConnecting = "Đang kết nối máy chủ..."
    override val statusQueued = "Đang xếp hàng chờ..."
    override val statusPausedHint = "Đã tạm dừng • Nhấn ▶ để tải tiếp"
    override val statusCompletedSaved = "Hoàn tất • Đã lưu vào Tệp tải xuống"
    override val statusFailed = "Tải thất bại"
    override val emptyTitle = "Sẵn sàng tăng tốc tải xuống"
    override val emptySubtitle = "Dán link trực tiếp, chia sẻ từ Chrome, hoặc duyệt web ngay trong tab Trình duyệt để tự động bắt link tải đa luồng."
    override val enterLink = "Nhập link"
    override val openBrowser = "Mở trình duyệt"
    override val addLinkFabDesc = "Thêm liên kết tải"
    override val multiThreadTitle = "Tải xuống đa luồng"
    override val closeDesc = "Đóng"
    override val urlLabel = "Liên kết tải xuống (URL)"
    override val pasteLinkDesc = "Dán link"
    override val checkLinkDesc = "Kiểm tra link"
    override val probingServer = "Đang kiểm tra dung lượng & hỗ trợ đa luồng..."
    override val probeErrorPrefix = "Không thể đọc trước header"
    override val probeErrorHint = "Bạn vẫn có thể nhấn Tải ngay để thử tải trực tiếp."
    override val sizePrefix = "Dung lượng"
    override val sizeAutoOnStart = "Sẽ xác định khi tải"
    override val rangeSupportedMsg = "Máy chủ hỗ trợ chia nhỏ byte (Accept-Ranges: bytes)"
    override val singleThreadOrUncheckedMsg = "Chế độ 1 luồng hoặc chưa kiểm tra Range"
    override val saveFileNameLabel = "Tên tệp lưu"
    override val parallelThreadsLabel = "Số luồng tải song song"
    override val cancel = "Hủy"
    override val startDownloadNow = "Bắt đầu tải ngay"
    override val sourceLinkLabel = "Liên kết nguồn"
    override val copyUrlDesc = "Sao chép URL"
    override val currentSpeedLabel = "Tốc độ hiện tại"
    override val etaLabel = "Thời gian còn lại"
    override val multiThreadInfoLabel = "Đa luồng"
    override val rangeSupportedShort = "luồng (Hỗ trợ Range)"
    override val singleThreadShort = "1 luồng"
    override val formatLabel = "Định dạng"
    override val errorLabel = "Thông báo lỗi"
    override val perThreadDetailsTitle = "Chi tiết từng luồng"
    override val threadPrefix = "Luồng"
    override val openFile = "Mở tệp"
    override val shareFile = "Chia sẻ"
    override val pauseDownload = "Tạm dừng tải"
    override val resumeMultiThread = "Tiếp tục tải đa luồng"
    override val deleteLocalFile = "Xóa cả tệp trên thiết bị"
    override val deleteBtn = "Xóa"
    override val linkFromPrefix = "Liên kết từ"
    override val chooseActionTitle = "Chọn cách xử lý liên kết"
    override val openInDownloadBrowserTitle = "Mở trong Trình duyệt Download"
    override val openInDownloadBrowserSubtitle = "Tự động nhận diện video/audio & chọn nhiều chất lượng (YouTube, TikTok, Facebook...)"
    override val directMultiThreadTitle = "Tải trực tiếp đa luồng"
    override val directMultiThreadSubtitle = "Tải tệp ngay với động cơ chia luồng tốc độ cao (phù hợp link tệp ZIP, APK, MP4, PDF...)"
    override val recommendedBadge = "Gợi ý"
    override val optionsWord = "tùy chọn"
    override val chooseQualityTitle = "Chọn chất lượng tải về"
    override val rescanPage = "Quét lại trang"
    override val clearList = "Xóa danh sách"
    override val noMediaDetectedTitle = "Chưa phát hiện luồng media"
    override val noMediaDetectedHint = "Hãy nhấn phát video (Play) trên trang web rồi bấm 'Quét lại trang' để bắt các luồng chất lượng cao."
    override val customizeThreadsDesc = "Tùy chỉnh luồng"
    override val durationLabel = "Độ dài"
    override val qualityLabelTitle = "Chất lượng"
    override val sizeLabelTitle = "Dung lượng"
    override val unknownShort = "Chưa rõ"
    override val audioOnlyLabel = "Chỉ âm thanh"
    override val extractAudioBadge = "Chỉ tải âm thanh từ video"
    override val filterMediaAll = "Tất cả"
    override val filterMediaVideo = "Video"
    override val filterMediaAudio = "Chỉ âm thanh"
    override val audioOnlyCardHint = "Chỉ tải âm thanh (M4A)"
    override val browserHomeTitle = "Trang chủ"
    override val browserUrlHint = "Nhập URL hoặc tìm kiếm..."
    override val bookmarkAddDesc = "Lưu dấu trang"
    override val backDesc = "Quay lại"
    override val forwardDesc = "Tiến tới"
    override val stopDesc = "Dừng"
    override val reloadDesc = "Tải lại"
    override val scanMedia = "Quét media"
    override val downloadMediaBtn = "Tải về"
    override val browserBannerTitle = "Nhận diện Video & Chọn Chất Lượng"
    override val browserBannerSubtitle = "Mở YouTube, TikTok, Facebook hoặc trang web bất kỳ — nút Tải về sẽ tự hiện với các mức chất lượng (1080p, 720p, 480p, Audio...) để tải đa luồng."
    override val quickAccessTitle = "Truy cập nhanh & Mạng xã hội"
    override val deleteBookmarkDesc = "Xóa dấu trang"
    override val settingsTitle = "Cài đặt"
    override val engineSectionTitle = "Động cơ tải đa luồng"
    override val defaultThreadsPerFile = "Số luồng mặc định mỗi tệp"
    override val maxConcurrentDownloads = "Tải đồng thời tối đa"
    override val filesUnit = "tệp"
    override val linkCatchingSectionTitle = "Tự động bắt link từ trình duyệt"
    override val clipboardSwitchTitle = "Bắt link từ bộ nhớ tạm (Clipboard)"
    override val clipboardSwitchSubtitle = "Tự gợi ý tải khi bạn sao chép URL ở Chrome / ứng dụng ngoài"
    override val snifferSwitchTitle = "Dò tệp & media trên trình duyệt"
    override val snifferSwitchSubtitle = "Tự động phát hiện file nén, APK, PDF, video/audio khi duyệt web"
    override val externalBrowserTitle = "Bắt link trực tiếp từ Chrome / Trình duyệt ngoài"
    override val externalBrowserSubtitle = "Khi bạn chia sẻ (Share → Download) hoặc nhấn vào tệp tải từ Chrome / trình duyệt ngoài, ứng dụng sẽ cho phép chọn: Mở trong Trình duyệt Download (để tự bắt video YouTube, TikTok, Facebook và chọn nhiều chất lượng) hoặc Tải trực tiếp đa luồng."
    override val openDefaultLinkSettings = "Mở cài đặt liên kết mặc định của hệ thống"
    override val networkThemeLangTitle = "Mạng, Giao diện & Ngôn ngữ"
    override val wifiOnlyTitle = "Chỉ tải qua Wi-Fi"
    override val wifiOnlySubtitle = "Tạm hoãn tự động tải khi chỉ có dữ liệu di động (4G/5G)"
    override val themeLabel = "Giao diện hiển thị"
    override val themeSystem = "Theo hệ thống"
    override val themeDarkAmoled = "Tối (AMOLED)"
    override val themeLight = "Sáng"
    override val languageLabel = "Ngôn ngữ ứng dụng"
    override val langVietnamese = "Tiếng Việt"
    override val langEnglish = "English"
    override val backgroundBatteryTitle = "Chạy ngầm & Tiết kiệm pin"
    override val batteryExemptedDesc = "Đã cấp quyền chạy ngầm không giới hạn (bỏ qua tối ưu hóa pin của hệ thống). Quá trình tải đa luồng sẽ tiếp tục ổn định kể cả khi tắt màn hình."
    override val batteryRestrictedDesc = "Hệ thống đang áp dụng tiết kiệm pin, có thể tạm ngắt kết nối khi tắt màn hình. Hãy cấp quyền bỏ qua tiết kiệm pin để tải ngầm mượt mà."
    override val requestBatteryExemptionBtn = "Bỏ qua tiết kiệm pin hệ thống"
    override val batteryExemptedBtn = "Đã bỏ qua tiết kiệm pin • Mở cài đặt pin"
    override val aboutSectionTitle = "Giới thiệu & Liên hệ"
    override val writtenByHoiclub = "Ứng dụng được viết bởi hoiclub"
    override val contactInfoLabel = "Thông tin liên hệ"
    override val copyEmailDesc = "Sao chép email"
    override val sendMailBtn = "Gửi mail"
    override val mailSubject = "Góp ý ứng dụng Download"
    override val batteryDialogTitle = "Cho phép chạy ngầm khi tải"
    override val batteryDialogBody = "Để tải xuống đa luồng không bị hệ thống tạm dừng khi tắt màn hình hoặc chuyển sang ứng dụng khác, hãy cho phép Download bỏ qua tối ưu hóa pin."
    override val allowNow = "Cho phép ngay"
    override val laterBtn = "Để sau"
    override val msgDownloadAdded = "Đã thêm"
    override val msgDownloadCompleted = "Tải xong"
    override val msgDownloadFailed = "Lỗi tải"
    override val msgBookmarkSaved = "Đã lưu dấu trang"
    override val msgInvalidUrl = "Đường dẫn không hợp lệ"
    override val msgEnterValidHttpUrl = "Vui lòng nhập đường dẫn http:// hoặc https:// hợp lệ"
    override val msgEmailCopied = "Đã sao chép email hoiclub@gmail.com"
    override val msgUrlCopied = "Đã sao chép liên kết"
    override val msgYoutubeExtracting = "Đang phân tích các luồng video & âm thanh YouTube..."
    override val msgYoutubeExtractFailed = "Không lấy được luồng tải trực tiếp từ YouTube. Hãy mở bằng Trình duyệt Download và nhấn phát video."
    override val adBlockSwitchTitle = "Chặn quảng cáo trình duyệt (AdBlock)"
    override val adBlockSwitchSubtitle = "Chặn banner, pop-up chuyển hướng và tự bỏ qua quảng cáo video khi duyệt web"
    override val adBlockOnDesc = "Đang bật chặn quảng cáo"
    override val adBlockOffDesc = "Đang tắt chặn quảng cáo"
    override val adBlockEnabledMsg = "Đã bật chặn quảng cáo trình duyệt"
    override val adBlockDisabledMsg = "Đã tắt chặn quảng cáo trình duyệt"
    override val adsBlockedBadge = "đã chặn"
    override val historyBtnDesc = "Lịch sử duyệt web"
    override val historySheetTitle = "Lịch sử trình duyệt"
    override val historySearchHint = "Tìm theo tiêu đề hoặc URL..."
    override val historyClearAll = "Xóa tất cả"
    override val historyClearConfirmTitle = "Xóa toàn bộ lịch sử?"
    override val historyClearConfirmBody = "Tất cả các trang web đã lưu trong lịch sử trình duyệt sẽ bị xóa."
    override val historyEmptyTitle = "Chưa có lịch sử duyệt web"
    override val historyEmptyHint = "Các trang bạn truy cập trong Trình duyệt Download sẽ tự động được lưu tại đây."
    override val historyDeleteEntryDesc = "Xóa mục lịch sử"
    override val historyClearedMsg = "Đã xóa toàn bộ lịch sử trình duyệt"
    override val recentHistoryTitle = "Lịch sử gần đây"
    override val refreshLinkBtn = "Làm mới link"
    override val replaceLinkBtn = "Thay thế link"
    override val replaceLinkDialogTitle = "Thay thế hoặc làm mới link tải"
    override val newUrlLabel = "Liên kết tải mới (hoặc URL trang video)"
    override val keepProgressLabel = "Giữ lại phần đã tải nếu cùng tệp"
    override val keepProgressHint = "Tiếp tục tải từ phần đã có nếu máy chủ hỗ trợ Range và cùng kích thước"
    override val openSourcePageCaptureBtn = "Mở trang gốc để bắt lại link"
    override val applyReplacementBtn = "Cập nhật & Tải lại"
    override val recaptureBannerPrefix = "Đang bắt link mới cho:"
    override val msgRefreshingLink = "Đang làm mới liên kết tải..."
    override val msgLinkRefreshedResumed = "Đã làm mới link, đang tiếp tục tải"
    override val msgLinkRefreshNeedManual = "Không tự làm mới được link — hãy thay thế link mới hoặc mở lại trang gốc"
    override val msgLinkReplacedResumed = "Đã thay thế link mới, đang tải lại"
    override val msgLinkReplaceFailed = "Không thể cập nhật link mới"
    override val updateSectionTitle = "Cập nhật ứng dụng"
    override val currentVersionPrefix = "Phiên bản hiện tại:"
    override val updateSourceLabel = "Nguồn cập nhật: GitHub Releases (hoiclub/Dawnload)"
    override val checkForUpdateBtn = "Kiểm tra cập nhật"
    override val checkingUpdate = "Đang kiểm tra phiên bản mới..."
    override val upToDateMsg = "Bạn đang dùng phiên bản mới nhất"
    override val updateAvailableTitle = "Có bản cập nhật mới"
    override val newVersionLabel = "Phiên bản mới"
    override val releaseNotesLabel = "Nội dung thay đổi"
    override val noReleaseNotes = "Không có ghi chú phát hành."
    override val downloadAndInstallBtn = "Tải & Cài đặt"
    override val downloadingUpdate = "Đang tải bản cập nhật..."
    override val readyToInstallTitle = "Sẵn sàng cài đặt"
    override val readyToInstallMsg = "Đã tải xong tệp APK mới. Bấm Cài đặt ngay để nâng cấp ứng dụng."
    override val installNowBtn = "Cài đặt ngay"
    override val installPermissionNeededMsg = "Hãy bật quyền 'Cài đặt ứng dụng không xác định' cho Download rồi bấm Cài đặt ngay."
    override val noReleaseYetTitle = "Chưa có bản phát hành trên GitHub"
    override val noReleaseYetMsg = "Kho hoiclub/Dawnload chưa có Release kèm tệp APK nào. Hãy tạo Tag/Release mới trên GitHub để ứng dụng tự phát hiện bản cập nhật."
    override val openReleasesPageBtn = "Mở trang Releases"
    override val updateErrorTitle = "Không thể kiểm tra cập nhật"
    override val updateErrorPrefix = "Lỗi cập nhật:"
    override val retryBtn = "Thử lại"
    override val storageSectionTitle = "Vị trí lưu trữ tải về"
    override val storageCurrentPathLabel = "Thư mục hiện tại:"
    override val storageCurrentHint = "Các tệp tải xong sẽ được lưu vào thư mục này. Bạn có thể chọn nhanh thư mục Tải xuống hoặc chọn bất kỳ thư mục nào trên máy / thẻ nhớ."
    override val storageModeSubfolder = "Downloads/Download"
    override val storageModeDownloadsRoot = "Downloads"
    override val storageModeCustom = "Thư mục tùy chọn"
    override val storagePickFolderBtn = "Chọn thư mục"
    override val storageOpenFolderBtn = "Mở thư mục"
    override val storageInternalLabel = "Bộ nhớ trong"
    override val msgStorageUpdated = "Đã đổi vị trí lưu thành:"
    override val msgOpenFolderFailed = "Không mở được trình quản lý tệp trên máy"
    override val renameFileBtn = "Đổi tên"
    override val renameDialogTitle = "Đổi tên tệp"
    override val renameFileLabel = "Tên tệp mới"
    override val renameConfirmBtn = "Lưu tên"
    override val msgFileRenamed = "Đã đổi tên thành:"
    override val msgRenameFailed = "Không thể đổi tên tệp"
    override val speedLimitTitle = "Giới hạn tốc độ tải (toàn cục)"
    override val speedLimitUnlimited = "Không giới hạn"
    override val speedLimitActiveBadge = "Giới hạn"
    override val requestContextLabel = "Ngữ cảnh phiên web"
    override val mp4OutputBadge = "Xuất MP4"
    override val bitrateLabelTitle = "Bitrate"
    override val suggestedFileLabel = "Tên tệp gợi ý"
    override val verifiedMediaBadge = "Đã xác thực"
    override val verifyingMediaStatus = "Đang kiểm tra xác thực %d link media..."
    override val filteredJunkBadge = "Đã lọc %d link giả/lỗi"
    override val encryptedAes128Badge = "AES-128"
    override val drmUnsupportedBadge = "DRM (không hỗ trợ)"
    override val shortClipBadge = "Clip ngắn"
}

object EnAppStrings : AppStrings {
    override val language = AppLanguage.EN
    override val navDownloads = "Downloads"
    override val navBrowser = "Browser"
    override val navSettings = "Settings"
    override val filterAll = "All"
    override val filterActive = "Active"
    override val filterCompleted = "Completed"
    override val filterPaused = "Paused"
    override val filterFailed = "Failed"
    override val sortLabel = "Sort"
    override val sortNewest = "Newest"
    override val sortStatus = "By status"
    override val sortName = "File name (A-Z)"
    override val sortSize = "File size"
    override val catAll = "All"
    override val catVideo = "Video"
    override val catAudio = "Audio"
    override val catArchive = "Archive"
    override val catDocument = "Documents"
    override val catApk = "APK Apps"
    override val catImage = "Images"
    override val catOther = "Other"
    override val srcManual = "Manual Input"
    override val srcInternalBrowser = "Built-in Browser"
    override val srcBrowserSniffer = "Web Media Detector"
    override val srcExternalBrowser = "External Browser / Share"
    override val srcClipboard = "Clipboard"
    override val activeRunning = "active"
    override val completedCountLabel = "completed"
    override val defaultThreadsShort = "default threads"
    override val pauseAll = "Pause All"
    override val resumeAll = "Resume All"
    override val clearCompleted = "Clear Completed"
    override val searchHint = "Search file name or URL..."
    override val clearSearchDesc = "Clear search"
    override val searchDesc = "Search"
    override val clipboardDetectedTitle = "Link detected in clipboard"
    override val downloadShort = "Get"
    override val dismissDesc = "Dismiss"
    override val threadsWord = "threads"
    override val pauseDesc = "Pause"
    override val resumeDesc = "Resume"
    override val retryDesc = "Retry"
    override val openFileDesc = "Open file"
    override val etaRemainingPrefix = "ETA"
    override val statusConnecting = "Connecting to server..."
    override val statusQueued = "Queued..."
    override val statusPausedHint = "Paused • Tap ▶ to resume"
    override val statusCompletedSaved = "Completed • Saved to Downloads"
    override val statusFailed = "Download failed"
    override val emptyTitle = "Ready for High-Speed Downloads"
    override val emptySubtitle = "Paste a direct link, share from Chrome, or browse inside the Browser tab to auto-catch links and download multi-threaded."
    override val enterLink = "Add Link"
    override val openBrowser = "Open Browser"
    override val addLinkFabDesc = "Add download link"
    override val multiThreadTitle = "Multi-Thread Download"
    override val closeDesc = "Close"
    override val urlLabel = "Download URL"
    override val pasteLinkDesc = "Paste link"
    override val checkLinkDesc = "Probe link"
    override val probingServer = "Checking file size & multi-thread support..."
    override val probeErrorPrefix = "Unable to probe headers"
    override val probeErrorHint = "You can still tap Start Download to try direct downloading."
    override val sizePrefix = "Size"
    override val sizeAutoOnStart = "Detected on download"
    override val rangeSupportedMsg = "Server supports byte ranges (Accept-Ranges: bytes)"
    override val singleThreadOrUncheckedMsg = "Single-thread mode or Range unchecked"
    override val saveFileNameLabel = "Save as file name"
    override val parallelThreadsLabel = "Parallel download threads"
    override val cancel = "Cancel"
    override val startDownloadNow = "Start Download"
    override val sourceLinkLabel = "Source URL"
    override val copyUrlDesc = "Copy URL"
    override val currentSpeedLabel = "Current speed"
    override val etaLabel = "Time remaining"
    override val multiThreadInfoLabel = "Multi-thread"
    override val rangeSupportedShort = "threads (Range supported)"
    override val singleThreadShort = "1 thread"
    override val formatLabel = "Format"
    override val errorLabel = "Error message"
    override val perThreadDetailsTitle = "Per-thread segments"
    override val threadPrefix = "Thread"
    override val openFile = "Open File"
    override val shareFile = "Share"
    override val pauseDownload = "Pause Download"
    override val resumeMultiThread = "Resume Multi-Thread"
    override val deleteLocalFile = "Also delete file from device"
    override val deleteBtn = "Delete"
    override val linkFromPrefix = "Link from"
    override val chooseActionTitle = "Choose how to handle link"
    override val openInDownloadBrowserTitle = "Open in Download Browser"
    override val openInDownloadBrowserSubtitle = "Auto-detect video/audio & pick qualities (YouTube, TikTok, Facebook...)"
    override val directMultiThreadTitle = "Direct Multi-Thread Download"
    override val directMultiThreadSubtitle = "Download file immediately with multi-thread engine (best for ZIP, APK, MP4, PDF...)"
    override val recommendedBadge = "Recommended"
    override val optionsWord = "options"
    override val chooseQualityTitle = "Choose Download Quality"
    override val rescanPage = "Rescan Page"
    override val clearList = "Clear List"
    override val noMediaDetectedTitle = "No media streams detected yet"
    override val noMediaDetectedHint = "Press Play on the video inside the webpage, then tap 'Rescan Page' to capture high-quality streams."
    override val customizeThreadsDesc = "Customize threads"
    override val durationLabel = "Duration"
    override val qualityLabelTitle = "Quality"
    override val sizeLabelTitle = "Size"
    override val unknownShort = "Unknown"
    override val audioOnlyLabel = "Audio Only"
    override val extractAudioBadge = "Extract audio only from video"
    override val filterMediaAll = "All"
    override val filterMediaVideo = "Video"
    override val filterMediaAudio = "Audio Only"
    override val audioOnlyCardHint = "Audio track only (M4A)"
    override val browserHomeTitle = "Home"
    override val browserUrlHint = "Enter URL or search..."
    override val bookmarkAddDesc = "Bookmark page"
    override val backDesc = "Back"
    override val forwardDesc = "Forward"
    override val stopDesc = "Stop"
    override val reloadDesc = "Reload"
    override val scanMedia = "Scan Media"
    override val downloadMediaBtn = "Download"
    override val browserBannerTitle = "Smart Media & Quality Detector"
    override val browserBannerSubtitle = "Open YouTube, TikTok, Facebook, or any webpage — the Download button automatically appears with quality options (1080p, 720p, 480p, Audio...) for multi-thread downloading."
    override val quickAccessTitle = "Quick Access & Social"
    override val deleteBookmarkDesc = "Delete bookmark"
    override val settingsTitle = "Settings"
    override val engineSectionTitle = "Multi-Thread Engine"
    override val defaultThreadsPerFile = "Default threads per file"
    override val maxConcurrentDownloads = "Max concurrent downloads"
    override val filesUnit = "files"
    override val linkCatchingSectionTitle = "Browser Link Auto-Catch"
    override val clipboardSwitchTitle = "Auto-catch from Clipboard"
    override val clipboardSwitchSubtitle = "Suggest download when copying URLs from Chrome or other apps"
    override val snifferSwitchTitle = "Sniff media & files in Browser"
    override val snifferSwitchSubtitle = "Auto-detect archives, APKs, PDFs, video/audio while browsing"
    override val externalBrowserTitle = "Catch links from Chrome / External Browsers"
    override val externalBrowserSubtitle = "When you Share → Download or open downloadable links from external browsers, choose between Download Browser (to detect YouTube, TikTok, Facebook qualities) or Direct Multi-Thread Download."
    override val openDefaultLinkSettings = "Open System Default Link Settings"
    override val networkThemeLangTitle = "Network, Appearance & Language"
    override val wifiOnlyTitle = "Download over Wi-Fi only"
    override val wifiOnlySubtitle = "Pause automatic downloads on metered cellular data (4G/5G)"
    override val themeLabel = "Appearance"
    override val themeSystem = "System"
    override val themeDarkAmoled = "Dark (AMOLED)"
    override val themeLight = "Light"
    override val languageLabel = "App Language"
    override val langVietnamese = "Tiếng Việt"
    override val langEnglish = "English"
    override val backgroundBatteryTitle = "Background Execution & Battery"
    override val batteryExemptedDesc = "Unrestricted background execution granted (system battery optimization ignored). Multi-thread downloads continue smoothly with the screen off."
    override val batteryRestrictedDesc = "System battery optimization is active and may interrupt downloads when the screen turns off. Grant exemption for reliable background downloads."
    override val requestBatteryExemptionBtn = "Ignore System Battery Optimization"
    override val batteryExemptedBtn = "Battery Optimization Ignored • Open Settings"
    override val aboutSectionTitle = "About & Contact"
    override val writtenByHoiclub = "Written by hoiclub"
    override val contactInfoLabel = "Contact Information"
    override val copyEmailDesc = "Copy email"
    override val sendMailBtn = "Send Email"
    override val mailSubject = "Download App Feedback"
    override val batteryDialogTitle = "Allow Background Downloads"
    override val batteryDialogBody = "To prevent Android from pausing multi-thread downloads when the screen is off or switching apps, allow Download to ignore battery optimization."
    override val allowNow = "Allow Now"
    override val laterBtn = "Later"
    override val msgDownloadAdded = "Added"
    override val msgDownloadCompleted = "Completed"
    override val msgDownloadFailed = "Failed"
    override val msgBookmarkSaved = "Bookmark saved"
    override val msgInvalidUrl = "Invalid URL"
    override val msgEnterValidHttpUrl = "Please enter a valid http:// or https:// URL"
    override val msgEmailCopied = "Copied hoiclub@gmail.com"
    override val msgUrlCopied = "Copied URL"
    override val msgYoutubeExtracting = "Extracting YouTube video & audio streams..."
    override val msgYoutubeExtractFailed = "Could not extract direct YouTube streams. Open it in Download Browser and press Play."
    override val adBlockSwitchTitle = "Browser Ad Blocker"
    override val adBlockSwitchSubtitle = "Block ad networks, pop-up redirects, and auto-skip video ads while browsing"
    override val adBlockOnDesc = "Ad Blocker enabled"
    override val adBlockOffDesc = "Ad Blocker disabled"
    override val adBlockEnabledMsg = "Browser Ad Blocker enabled"
    override val adBlockDisabledMsg = "Browser Ad Blocker disabled"
    override val adsBlockedBadge = "blocked"
    override val historyBtnDesc = "Browser history"
    override val historySheetTitle = "Browser History"
    override val historySearchHint = "Search title or URL..."
    override val historyClearAll = "Clear All"
    override val historyClearConfirmTitle = "Clear all browsing history?"
    override val historyClearConfirmBody = "All visited pages stored in browser history will be removed."
    override val historyEmptyTitle = "No browsing history yet"
    override val historyEmptyHint = "Pages you visit inside Download Browser are saved here automatically."
    override val historyDeleteEntryDesc = "Delete history entry"
    override val historyClearedMsg = "Browser history cleared"
    override val recentHistoryTitle = "Recent History"
    override val refreshLinkBtn = "Refresh Link"
    override val replaceLinkBtn = "Replace Link"
    override val replaceLinkDialogTitle = "Replace or Refresh Download Link"
    override val newUrlLabel = "New download URL (or video page URL)"
    override val keepProgressLabel = "Keep downloaded progress if same file"
    override val keepProgressHint = "Resume from existing bytes if server supports Range and file size matches"
    override val openSourcePageCaptureBtn = "Open source page to recapture link"
    override val applyReplacementBtn = "Update & Resume"
    override val recaptureBannerPrefix = "Capturing new link for:"
    override val msgRefreshingLink = "Refreshing download link..."
    override val msgLinkRefreshedResumed = "Link refreshed, resuming download"
    override val msgLinkRefreshNeedManual = "Could not auto-refresh link — replace the URL or open source page"
    override val msgLinkReplacedResumed = "Link replaced, resuming download"
    override val msgLinkReplaceFailed = "Failed to replace download link"
    override val updateSectionTitle = "App Updates"
    override val currentVersionPrefix = "Current version:"
    override val updateSourceLabel = "Source: GitHub Releases (hoiclub/Dawnload)"
    override val checkForUpdateBtn = "Check for Updates"
    override val checkingUpdate = "Checking for new version..."
    override val upToDateMsg = "You are on the latest version"
    override val updateAvailableTitle = "Update Available"
    override val newVersionLabel = "New version"
    override val releaseNotesLabel = "Release notes"
    override val noReleaseNotes = "No release notes provided."
    override val downloadAndInstallBtn = "Download & Install"
    override val downloadingUpdate = "Downloading update..."
    override val readyToInstallTitle = "Ready to Install"
    override val readyToInstallMsg = "The new APK has been downloaded. Tap Install Now to upgrade."
    override val installNowBtn = "Install Now"
    override val installPermissionNeededMsg = "Allow 'Install unknown apps' for Download, then tap Install Now."
    override val noReleaseYetTitle = "No Release Published Yet"
    override val noReleaseYetMsg = "hoiclub/Dawnload has no GitHub Release with an APK yet. Create a tag or release on GitHub so the app can auto-detect updates."
    override val openReleasesPageBtn = "Open Releases Page"
    override val updateErrorTitle = "Update Check Failed"
    override val updateErrorPrefix = "Update error:"
    override val retryBtn = "Retry"
    override val storageSectionTitle = "Download Save Location"
    override val storageCurrentPathLabel = "Current folder:"
    override val storageCurrentHint = "Finished downloads are saved to this folder. Pick a Downloads preset or choose any custom folder on your device or SD card."
    override val storageModeSubfolder = "Downloads/Download"
    override val storageModeDownloadsRoot = "Downloads"
    override val storageModeCustom = "Custom folder"
    override val storagePickFolderBtn = "Choose folder"
    override val storageOpenFolderBtn = "Open folder"
    override val storageInternalLabel = "Internal storage"
    override val msgStorageUpdated = "Save location changed to:"
    override val msgOpenFolderFailed = "Could not open a file manager on this device"
    override val renameFileBtn = "Rename"
    override val renameDialogTitle = "Rename file"
    override val renameFileLabel = "New file name"
    override val renameConfirmBtn = "Save name"
    override val msgFileRenamed = "Renamed to:"
    override val msgRenameFailed = "Failed to rename file"
    override val speedLimitTitle = "Global speed limit"
    override val speedLimitUnlimited = "Unlimited"
    override val speedLimitActiveBadge = "Limit"
    override val requestContextLabel = "Request context"
    override val mp4OutputBadge = "MP4 output"
    override val bitrateLabelTitle = "Bitrate"
    override val suggestedFileLabel = "Suggested file"
    override val verifiedMediaBadge = "Verified"
    override val verifyingMediaStatus = "Verifying %d media links..."
    override val filteredJunkBadge = "Filtered %d fake/broken links"
    override val encryptedAes128Badge = "AES-128"
    override val drmUnsupportedBadge = "DRM (unsupported)"
    override val shortClipBadge = "Short clip"
}

fun stringsForLanguage(language: AppLanguage): AppStrings = when (language) {
    AppLanguage.VI -> ViAppStrings
    AppLanguage.EN -> EnAppStrings
}

val LocalAppStrings = staticCompositionLocalOf<AppStrings> { ViAppStrings }
