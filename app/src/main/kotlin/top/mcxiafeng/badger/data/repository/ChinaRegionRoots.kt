package top.mcxiafeng.badger.data.repository

/**
 * 国内区划的四个根节点。
 *
 * 已保存的联系人地区路径以这些编码开头，所以它们属于存储格式的一部分，而不是国家目录：
 * 「中国」对应高德返回的整棵国内区划树，其余三个是这棵树里港澳台节点的编码。
 */
internal object ChinaRegionRoots {
    val mainland = RegionNode(GaodeService.Domestic, "100000", "中国", COUNTRY_LEVEL)

    val all: List<RegionNode> = listOf(
        mainland,
        RegionNode(GaodeService.Domestic, "810000", "中国香港", COUNTRY_LEVEL),
        RegionNode(GaodeService.Domestic, "820000", "中国澳门", COUNTRY_LEVEL),
        RegionNode(GaodeService.Domestic, "710000", "中国台湾", COUNTRY_LEVEL),
    )

    fun byName(name: String): RegionNode? = all.firstOrNull { it.name == name.trim() }

    private const val COUNTRY_LEVEL = "country"
}
