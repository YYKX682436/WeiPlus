package h.Hchat.hooks.items.homebackground

internal object HomeBackgroundStore : ThemeImageStore(
    "Hchat_home_background", "hchat_home_background",
    listOf("微信", "通讯录", "发现", "我", "聊天背景", "朋友圈", "详情与设置页",
        "朋友圈个人主页", "朋友圈动态详情", "服务", "钱包", "收付款", "二维码收款"), 2048
) {
    const val ENABLED = "enabled"
    const val OPACITY = "opacity"
    const val DEFAULT_OPACITY = 40
    const val chatIndex = 4
    const val momentsIndex = 5
    const val detailIndex = 6
    const val albumIndex = 7
    const val postIndex = 8
    const val servicesIndex = 9
    const val walletIndex = 10
    const val paymentIndex = 11
    const val collectIndex = 12
    val tabs = targets.take(chatIndex)
}
