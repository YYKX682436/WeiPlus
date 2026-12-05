package h.Hchat.hooks.items.themeart

import h.Hchat.hooks.items.homebackground.ThemeImageStore

// Append slots to keep previously imported pictures assigned to the same control.
internal enum class ThemeArt(val group: String, val label: String, vararg val resources: String) {
    MENU("首页加号菜单", "菜单背景"),
    GROUP("首页加号菜单", "发起群聊", "ofm_group_chat_icon", "ofm_group_chat_green_icon"),
    FRIEND("首页加号菜单", "添加朋友", "ofm_add_icon", "ofm_add_green_icon"),
    SCAN("首页加号菜单", "扫一扫", "ofm_qrcode_icon"),
    PAY_MENU("首页加号菜单", "收付款", "receipt_payment_icon"),
    LIKE("朋友圈", "点赞", "friendactivity_comment_likeicon_normal", "friendactivity_comment_likeicon_pressed", "friendactivity_comment_likeicon_golden_normal", "friendactivity_comment_likeicon_golden_pressed"),
    LIKES("朋友圈", "点赞列表", "friendactivity_likeicon", "friendactivity_likeicon_golden"),
    COMMENT("朋友圈", "评论", "friendactivity_comment_writeicon_normal", "friendactivity_comment_writeicon_pressed", "friendactivity_comment_writeicon_golden_normal", "friendactivity_comment_writeicon_golden_pressed"),
    ACTIONS("朋友圈", "动态操作按钮", "friendactivity_comment_icon_normal", "friendactivity_comment_icon_pressed", "friendactivity_comment_icon_normal_dark", "friendactivity_comment_icon_pressed_dark", "friendactivity_comment_icon_golden_normal", "friendactivity_comment_icon_golden_pressed"),
    MIC("原生通话控件", "麦克风", "icons_filled_mike", "icons_outlined_mic_on", "mike_on_filled"),
    MUTE("原生通话控件", "麦克风静音", "icon_filled_mike_off", "icons_filled_mike_off", "icons_outlined_mic_off"),
    ANSWER("原生通话控件", "接听", "icons_filled_call", "icon_filled_voice_call"),
    HANGUP("原生通话控件", "挂断", "icon_filled_hangup", "icons_filled_call_end"),
    SPEAKER("原生通话控件", "扬声器", "icons_filled_volume_up", "icon_volume_on"),
    EAR("原生通话控件", "听筒", "icons_filled_ear"),
    BLUETOOTH("原生通话控件", "蓝牙", "icons_filled_bluetooth"),
    HEADSET("原生通话控件", "耳机", "icons_filled_headset"),
    CAMERA("原生通话控件", "切换摄像头", "icon_filled_switch_camera", "icons_filled_camera_switch"),
    PAY("服务与钱包", "收付款入口", "mall_pos_icon", "wallet_offline_icon"),
    WALLET("服务与钱包", "钱包入口", "mall_wallet_icon"),
    TRANSFER_FROM("聊天卡片", "收到的转账背景"),
    TRANSFER_TO("聊天卡片", "发出的转账背景"),
    PACKET_FROM("聊天卡片", "收到的红包背景"),
    PACKET_TO("聊天卡片", "发出的红包背景"),
    TRANSFER("聊天卡片", "待收款图标", "c2c_remittance_icon"),
    RECEIVED("聊天卡片", "已收款图标", "c2c_remittance_received_icon"),
    EXPIRED("聊天卡片", "已过期图标", "c2c_remittance_expired_icon"),
    CANCELLED("聊天卡片", "已退回图标", "c2c_remittance_rejected_icon", "c2c_remittance_cancle_icon"),
    PACKET("聊天卡片", "红包图标", "c2c_hongbao_icon_cn", "c2c_hongbao_icon_hk"),
    PHOTO("聊天加号面板", "相册", "panel_icon_pic"),
    TAKE_PHOTO("聊天加号面板", "拍摄", "panel_icon_camera", "panel_icon_sights"),
    VIDEO_CALL("聊天加号面板", "视频通话", "panel_icon_voip"),
    VOICE_CALL("聊天加号面板", "语音通话", "panel_icon_voipvoice"),
    LOCATION("聊天加号面板", "位置", "panel_icon_location"),
    MONEY("聊天加号面板", "转账", "panel_icon_transfer"),
    RED_PACKET("聊天加号面板", "红包", "panel_icon_luckymoney"),
    FAVORITE("聊天加号面板", "收藏", "panel_icon_fav"),
    CONTACT("聊天加号面板", "个人名片", "panel_icon_friendcard"),
    FILE("聊天加号面板", "文件", "panel_icon_file_explorer"),
    SPLIT("聊天加号面板", "群收款", "panel_icon_aa"),
    LIKED("朋友圈", "已赞", "icons_filled_like")
}

internal object ThemeArtStore : ThemeImageStore(
    "Hchat_theme_art", "hchat_theme_art", ThemeArt.entries.map { it.label }, 1024,
    ThemeArt.entries.filter { it.resources.isNotEmpty() }.map { it.ordinal }.toSet()
) {
    const val ENABLED = "enabled"
    const val OPACITY = "opacity"
    const val DEFAULT_OPACITY = 65
}
