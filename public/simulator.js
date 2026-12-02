// 模拟数据引擎：真实接口不可用时的降级数据源。
// 车辆按速度持续推进，ETA 依据剩余站距实时推算；枢纽提供多物理站台。
(function (root, factory) {
  if (typeof module === "object" && module.exports) module.exports = factory(require("./pinyin"));
  else root.MockSim = factory(root.Pinyin);
})(typeof self !== "undefined" ? self : this, function (Pinyin) {

const { toPinyinTokens, matchScore } = Pinyin;

const GAP_M = 850; // 平均站间距（米）

// ---------- 静态数据 ----------

function station(order, sId, sn, lat, lng, extra = {}) {
  return { order, sId, sn, wgsLat: lat, wgsLng: lng, ...extra };
}

const CITIES = [
  { cityId: "053", cityName: "石家庄", pinyin: "ShiJiaZhuang", supportSubway: true, hot: true },
  { cityId: "034", cityName: "上海", pinyin: "ShangHai", supportSubway: true, hot: true },
  { cityId: "027", cityName: "北京", pinyin: "BeiJing", supportSubway: true, hot: true },
  { cityId: "155", cityName: "杭州", pinyin: "HangZhou", supportSubway: true, hot: true },
];

// 人民广场枢纽：三个物理站台 + 地铁换乘
const HUB_RMGC = {
  physicalStId: "sim-hub-rmgc",
  namesakeStId: "sim-hub-rmgc-n1",
  sn: "人民广场",
  platforms: [
    {
      sId: "sim-sh-st-rmgc-a", sn: "人民广场（站台A）", lat: 31.2304, lng: 121.4737,
      distance: 60, note: "近西藏中路侧",
      lines: ["sim-sh-71", "sim-sh-37"],
      metros: [
        { name: "地铁1号线", lineNo: "1号线", color: "228,44,44" },
        { name: "地铁2号线", lineNo: "2号线", color: "140,194,32" },
      ],
    },
    {
      sId: "sim-sh-st-rmgc-b", sn: "人民广场（站台B）", lat: 31.2312, lng: 121.4742,
      distance: 120, note: "近黄陂北路侧",
      lines: ["sim-sh-921", "sim-sh-sd6"],
      metros: [
        { name: "地铁1号线", lineNo: "1号线", color: "228,44,44" },
        { name: "地铁8号线", lineNo: "8号线", color: "206,128,228" },
      ],
    },
    {
      sId: "sim-sh-st-rmgc-c", sn: "人民广场（站台C）", lat: 31.2318, lng: 121.4730,
      distance: 210, note: "近威海路侧 · 夜宵线",
      lines: ["sim-sh-312"],
      metros: [
        { name: "地铁2号线", lineNo: "2号线", color: "140,194,32" },
        { name: "地铁8号线", lineNo: "8号线", color: "206,128,228" },
      ],
    },
  ],
};

const LINES = [
  {
    cityId: "034",
    lineId: "sim-sh-71", name: "71路", lineNo: "sim71", direction: 0,
    startSn: "延安东路外滩", endSn: "申昆路枢纽站",
    firstTime: "05:30", lastTime: "23:30", price: "2元", stationsNum: 16,
    reverseLineId: "sim-sh-71r",
    stations: [
      station(1, "sim-sh-st-71-1", "延安东路外滩", 31.2392, 121.4909),
      station(2, "sim-sh-st-71-2", "西藏中路", 31.2331, 121.4743),
      station(3, "sim-sh-st-rmgc-a", "人民广场", 31.2304, 121.4737, {
        physicalStId: "sim-hub-rmgc", namesakeStId: "sim-hub-rmgc-n1",
        metros: [
          { name: "地铁1号线", lineNo: "1号线", color: "228,44,44" },
          { name: "地铁2号线", lineNo: "2号线", color: "140,194,32" },
        ],
      }),
      station(4, "sim-sh-st-71-4", "陕西北路", 31.2288, 121.4582),
      station(5, "sim-sh-st-71-5", "静安寺", 31.2247, 121.4453, {
        metros: [{ name: "地铁2号线", lineNo: "2号线", color: "140,194,32" }],
      }),
      station(6, "sim-sh-st-71-6", "华山路", 31.2199, 121.4401),
      station(7, "sim-sh-st-71-7", "江苏路", 31.2185, 121.4288, {
        metros: [{ name: "地铁11号线", lineNo: "11号线", color: "120,80,170" }],
      }),
      station(8, "sim-sh-st-71-8", "中山公园", 31.2183, 121.4197, {
        metros: [
          { name: "地铁2号线", lineNo: "2号线", color: "140,194,32" },
          { name: "地铁3号线", lineNo: "3号线", color: "240,190,60" },
        ],
      }),
      station(9, "sim-sh-st-71-9", "长宁路", 31.2166, 121.4052),
      station(10, "sim-sh-st-71-10", "娄山关路", 31.2132, 121.3955),
      station(11, "sim-sh-st-71-11", "仙霞路", 31.2101, 121.3874),
      station(12, "sim-sh-st-71-12", "水城路", 31.2077, 121.3798),
      station(13, "sim-sh-st-71-13", "虹梅路", 31.2042, 121.3702),
      station(14, "sim-sh-st-71-14", "莲花路", 31.1998, 121.3611),
      station(15, "sim-sh-st-71-15", "虹莘路", 31.1963, 121.3522),
      station(16, "sim-sh-st-71-16", "申昆路枢纽站", 31.1938, 121.3445, {
        physicalStId: "sim-hub-skl", namesakeStId: "sim-hub-skl-n1",
      }),
    ],
  },
  {
    cityId: "034",
    lineId: "sim-sh-71r", name: "71路", lineNo: "sim71", direction: 1,
    startSn: "申昆路枢纽站", endSn: "延安东路外滩",
    firstTime: "04:30", lastTime: "22:30", price: "2元", stationsNum: 16,
    reverseLineId: "sim-sh-71",
    stations: [], // 运行时反向生成
  },
  {
    cityId: "034",
    lineId: "sim-sh-37", name: "37路", lineNo: "sim37", direction: 0,
    startSn: "菊园", endSn: "扬州路齐齐哈尔路",
    firstTime: "05:00", lastTime: "23:00", price: "2元", stationsNum: 12,
    reverseLineId: "sim-sh-37r",
    stations: [
      station(1, "sim-sh-st-37-1", "菊园", 31.2438, 121.5102),
      station(2, "sim-sh-st-37-2", "浦东大道", 31.2412, 121.5058),
      station(3, "sim-sh-st-37-3", "东方医院", 31.2381, 121.5012),
      station(4, "sim-sh-st-37-4", "陆家嘴", 31.2354, 121.4977, {
        metros: [
          { name: "地铁2号线", lineNo: "2号线", color: "140,194,32" },
          { name: "地铁14号线", lineNo: "14号线", color: "97,96,32" },
        ],
      }),
      station(5, "sim-sh-st-37-5", "东昌路", 31.2332, 121.4941),
      station(6, "sim-sh-st-37-6", "浦东南路", 31.2318, 121.4895),
      station(7, "sim-sh-st-37-7", "延安东路外滩", 31.2392, 121.4909),
      station(8, "sim-sh-st-rmgc-a", "人民广场", 31.2304, 121.4737, {
        physicalStId: "sim-hub-rmgc", namesakeStId: "sim-hub-rmgc-n1",
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      }),
      station(9, "sim-sh-st-37-9", "黄陂北路", 31.2295, 121.4701),
      station(10, "sim-sh-st-37-10", "石门一路", 31.2281, 121.4642),
      station(11, "sim-sh-st-37-11", "南京西路", 31.2277, 121.4588),
      station(12, "sim-sh-st-37-12", "扬州路齐齐哈尔路", 31.2262, 121.4521),
    ],
  },
  {
    cityId: "034",
    lineId: "sim-sh-37r", name: "37路", lineNo: "sim37", direction: 1,
    startSn: "扬州路齐齐哈尔路", endSn: "菊园",
    firstTime: "05:10", lastTime: "23:10", price: "2元", stationsNum: 12,
    reverseLineId: "sim-sh-37",
    stations: [],
  },
  {
    cityId: "034",
    lineId: "sim-sh-921", name: "921路", lineNo: "sim921", direction: 0,
    startSn: "外滩", endSn: "东方路栖霞路",
    firstTime: "05:20", lastTime: "22:50", price: "2元", stationsNum: 10,
    reverseLineId: "sim-sh-921r",
    stations: [
      station(1, "sim-sh-st-921-1", "外滩", 31.2401, 121.4905),
      station(2, "sim-sh-st-921-2", "河南中路", 31.2372, 121.4851),
      station(3, "sim-sh-st-rmgc-b", "人民广场", 31.2312, 121.4742, {
        physicalStId: "sim-hub-rmgc", namesakeStId: "sim-hub-rmgc-n1",
        metros: [{ name: "地铁8号线", lineNo: "8号线", color: "206,128,228" }],
      }),
      station(4, "sim-sh-st-921-4", "成都北路", 31.2301, 121.4688),
      station(5, "sim-sh-st-921-5", "石门二路", 31.2288, 121.4621),
      station(6, "sim-sh-st-921-6", "新闸路", 31.2274, 121.4556),
      station(7, "sim-sh-st-921-7", "北京西路", 31.2261, 121.4498),
      station(8, "sim-sh-st-921-8", "威海路", 31.2248, 121.4432),
      station(9, "sim-sh-st-921-9", "延安中路", 31.2233, 121.4377),
      station(10, "sim-sh-st-921-10", "东方路栖霞路", 31.2219, 121.4312),
    ],
  },
  {
    cityId: "034",
    lineId: "sim-sh-921r", name: "921路", lineNo: "sim921", direction: 1,
    startSn: "东方路栖霞路", endSn: "外滩",
    firstTime: "05:25", lastTime: "22:55", price: "2元", stationsNum: 10,
    reverseLineId: "sim-sh-921",
    stations: [],
  },
  {
    cityId: "034",
    lineId: "sim-sh-sd6", name: "隧道六线", lineNo: "simsd6", direction: 0,
    startSn: "人民广场", endSn: "东昌路渡口",
    firstTime: "05:40", lastTime: "23:20", price: "2元", stationsNum: 8,
    reverseLineId: "sim-sh-sd6r",
    stations: [
      station(1, "sim-sh-st-rmgc-b", "人民广场", 31.2312, 121.4742, {
        physicalStId: "sim-hub-rmgc", namesakeStId: "sim-hub-rmgc-n1",
      }),
      station(2, "sim-sh-st-sd6-2", "福州路", 31.2328, 121.4802),
      station(3, "sim-sh-st-sd6-3", "延安东路隧道", 31.2341, 121.4861),
      station(4, "sim-sh-st-sd6-4", "陆家嘴环路", 31.2352, 121.4933),
      station(5, "sim-sh-st-sd6-5", "银城中路", 31.2342, 121.4981),
      station(6, "sim-sh-st-sd6-6", "东昌路", 31.2332, 121.4941),
      station(7, "sim-sh-st-sd6-7", "浦东南路", 31.2318, 121.4895),
      station(8, "sim-sh-st-sd6-8", "东昌路渡口", 31.2348, 121.5012),
    ],
  },
  {
    cityId: "034",
    lineId: "sim-sh-sd6r", name: "隧道六线", lineNo: "simsd6", direction: 1,
    startSn: "东昌路渡口", endSn: "人民广场",
    firstTime: "05:45", lastTime: "23:25", price: "2元", stationsNum: 8,
    reverseLineId: "sim-sh-sd6",
    stations: [],
  },
  {
    cityId: "034",
    lineId: "sim-sh-312", name: "312路（夜宵）", lineNo: "sim312", direction: 0,
    startSn: "人民广场", endSn: "上海南站",
    firstTime: "23:30", lastTime: "04:30", price: "3元", stationsNum: 9,
    reverseLineId: "sim-sh-312r",
    stations: [
      station(1, "sim-sh-st-rmgc-c", "人民广场", 31.2318, 121.4730, {
        physicalStId: "sim-hub-rmgc", namesakeStId: "sim-hub-rmgc-n1",
      }),
      station(2, "sim-sh-st-312-2", "淮海中路", 31.2241, 121.4648),
      station(3, "sim-sh-st-312-3", "衡山路", 31.2142, 121.4541),
      station(4, "sim-sh-st-312-4", "徐家汇", 31.1952, 121.4372, {
        metros: [
          { name: "地铁1号线", lineNo: "1号线", color: "228,44,44" },
          { name: "地铁9号线", lineNo: "9号线", color: "120,190,210" },
        ],
      }),
      station(5, "sim-sh-st-312-5", "漕溪北路", 31.1887, 121.4331),
      station(6, "sim-sh-st-312-6", "上海体育馆", 31.1842, 121.4312),
      station(7, "sim-sh-st-312-7", "龙漕路", 31.1778, 121.4288),
      station(8, "sim-sh-st-312-8", "石龙路", 31.1712, 121.4251),
      station(9, "sim-sh-st-312-9", "上海南站", 31.1634, 121.4288, {
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      }),
    ],
  },
  {
    cityId: "034",
    lineId: "sim-sh-312r", name: "312路（夜宵）", lineNo: "sim312", direction: 1,
    startSn: "上海南站", endSn: "人民广场",
    firstTime: "23:40", lastTime: "04:40", price: "3元", stationsNum: 9,
    reverseLineId: "sim-sh-312",
    stations: [],
  },
  // ---------- 石家庄 ----------
  {
    cityId: "053",
    lineId: "sim-sjz-1", name: "1路", lineNo: "simsjz1", direction: 0,
    startSn: "火车站", endSn: "正定古城",
    firstTime: "05:30", lastTime: "22:30", price: "1元", stationsNum: 12,
    reverseLineId: "sim-sjz-1r",
    stations: [
      station(1, "sim-sjz-st-1-1", "火车站", 38.0462, 114.4886, {
        physicalStId: "sim-hub-sjz-hcz", namesakeStId: "sim-hub-sjz-hcz-n1",
        metros: [{ name: "地铁3号线", lineNo: "3号线", color: "240,190,60" }],
      }),
      station(2, "sim-sjz-st-1-2", "解放广场", 38.0473, 114.4769),
      station(3, "sim-sjz-st-1-3", "新百广场", 38.0489, 114.4831, {
        physicalStId: "sim-hub-sjz-xb", namesakeStId: "sim-hub-sjz-xb-n1",
        metros: [
          { name: "地铁1号线", lineNo: "1号线", color: "228,44,44" },
          { name: "地铁3号线", lineNo: "3号线", color: "240,190,60" },
        ],
      }),
      station(4, "sim-sjz-st-1-4", "北国商城", 38.0442, 114.5062, {
        physicalStId: "sim-hub-sjz-bgsc", namesakeStId: "sim-hub-sjz-bgsc-n1",
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      }),
      station(5, "sim-sjz-st-1-5", "博物院", 38.0412, 114.5183),
      station(6, "sim-sjz-st-1-6", "裕华路", 38.0398, 114.5301),
      station(7, "sim-sjz-st-1-7", "万达广场", 38.0281, 114.5231),
      station(8, "sim-sjz-st-1-8", "河北师大", 38.0189, 114.5201),
      station(9, "sim-sjz-st-1-9", "南焦客运站", 38.0081, 114.5283),
      station(10, "sim-sjz-st-1-10", "东二环", 38.0233, 114.5481),
      station(11, "sim-sjz-st-1-11", "正定机场路口", 38.0902, 114.5601),
      station(12, "sim-sjz-st-1-12", "正定古城", 38.1446, 114.5688, {
        physicalStId: "sim-hub-sjz-zd", namesakeStId: "sim-hub-sjz-zd-n1",
      }),
    ],
  },
  {
    cityId: "053",
    lineId: "sim-sjz-1r", name: "1路", lineNo: "simsjz1", direction: 1,
    startSn: "正定古城", endSn: "火车站",
    firstTime: "05:40", lastTime: "22:40", price: "1元", stationsNum: 12,
    reverseLineId: "sim-sjz-1",
    stations: [],
  },
  {
    cityId: "053",
    lineId: "sim-sjz-5", name: "5路", lineNo: "simsjz5", direction: 0,
    startSn: "世纪公园", endSn: "石家庄站",
    firstTime: "06:00", lastTime: "21:30", price: "1元", stationsNum: 9,
    reverseLineId: "sim-sjz-5r",
    stations: [
      station(1, "sim-sjz-st-5-1", "世纪公园", 38.0233, 114.5342),
      station(2, "sim-sjz-st-5-2", "万达广场", 38.0281, 114.5231),
      station(3, "sim-sjz-st-5-3", "裕华路", 38.0398, 114.5301),
      station(4, "sim-sjz-st-5-4", "北国商城", 38.0442, 114.5062, {
        physicalStId: "sim-hub-sjz-bgsc", namesakeStId: "sim-hub-sjz-bgsc-n1",
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      }),
      station(5, "sim-sjz-st-5-5", "新百广场", 38.0489, 114.4831, {
        physicalStId: "sim-hub-sjz-xb", namesakeStId: "sim-hub-sjz-xb-n1",
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      }),
      station(6, "sim-sjz-st-5-6", "中山路", 38.0478, 114.4702),
      station(7, "sim-sjz-st-5-7", "平安公园", 38.0451, 114.4621),
      station(8, "sim-sjz-st-5-8", "东风路", 38.0432, 114.4541),
      station(9, "sim-sjz-st-5-9", "石家庄站", 38.0462, 114.4886, {
        physicalStId: "sim-hub-sjz-hcz", namesakeStId: "sim-hub-sjz-hcz-n1",
        metros: [{ name: "地铁3号线", lineNo: "3号线", color: "240,190,60" }],
      }),
    ],
  },
  {
    cityId: "053",
    lineId: "sim-sjz-5r", name: "5路", lineNo: "simsjz5", direction: 1,
    startSn: "石家庄站", endSn: "世纪公园",
    firstTime: "06:10", lastTime: "21:40", price: "1元", stationsNum: 9,
    reverseLineId: "sim-sjz-5",
    stations: [],
  },
  // ---------- 北京 ----------
  {
    cityId: "027",
    lineId: "sim-bj-1", name: "1路", lineNo: "simbj1", direction: 0,
    startSn: "青龙桥", endSn: "四惠站",
    firstTime: "05:00", lastTime: "23:00", price: "2元", stationsNum: 14,
    reverseLineId: "sim-bj-1r",
    stations: [
      station(1, "sim-bj-st-1-1", "青龙桥", 39.9712, 116.3265),
      station(2, "sim-bj-st-1-2", "万寿路", 39.9388, 116.3021),
      station(3, "sim-bj-st-1-3", "公主坟", 39.9082, 116.3102, {
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      }),
      station(4, "sim-bj-st-1-4", "军事博物馆", 39.9041, 116.3188),
      station(5, "sim-bj-st-1-5", "木樨地", 39.9002, 116.3265),
      station(6, "sim-bj-st-1-6", "南礼士路", 39.8988, 116.3341),
      station(7, "sim-bj-st-1-7", "复兴门", 39.9082, 116.3432, {
        metros: [{ name: "地铁2号线", lineNo: "2号线", color: "60,120,220" }],
      }),
      station(8, "sim-bj-st-1-8", "西单", 39.9122, 116.3722, {
        metros: [{ name: "地铁4号线", lineNo: "4号线", color: "60,190,160" }],
      }),
      station(9, "sim-bj-st-1-9", "中山公园", 39.9132, 116.3881),
      station(10, "sim-bj-st-1-10", "天安门西", 39.9142, 116.3922),
      station(11, "sim-bj-st-1-11", "天安门东", 39.9142, 116.3988, {
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      }),
      station(12, "sim-bj-st-1-12", "王府井", 39.9152, 116.4062),
      station(13, "sim-bj-st-1-13", "北京站口东", 39.9132, 116.4221),
      station(14, "sim-bj-st-1-14", "四惠站", 39.9082, 116.4882, {
        physicalStId: "sim-hub-sihui", namesakeStId: "sim-hub-sihui-n1",
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      }),
    ],
  },
  {
    cityId: "027",
    lineId: "sim-bj-1r", name: "1路", lineNo: "simbj1", direction: 1,
    startSn: "四惠站", endSn: "青龙桥",
    firstTime: "05:10", lastTime: "23:10", price: "2元", stationsNum: 14,
    reverseLineId: "sim-bj-1",
    stations: [],
  },
  {
    cityId: "027",
    lineId: "sim-bj-52", name: "52路", lineNo: "simbj52", direction: 0,
    startSn: "平乐园", endSn: "西直门",
    firstTime: "05:30", lastTime: "22:30", price: "2元", stationsNum: 11,
    reverseLineId: "sim-bj-52r",
    stations: [
      station(1, "sim-bj-st-52-1", "平乐园", 39.8792, 116.4788),
      station(2, "sim-bj-st-52-2", "劲松桥", 39.8832, 116.4602),
      station(3, "sim-bj-st-52-3", "双井", 39.8912, 116.4522, {
        metros: [{ name: "地铁10号线", lineNo: "10号线", color: "120,190,210" }],
      }),
      station(4, "sim-bj-st-52-4", "广渠门", 39.8962, 116.4322),
      station(5, "sim-bj-st-52-5", "磁器口", 39.8972, 116.4188),
      station(6, "sim-bj-st-52-6", "崇文门", 39.9022, 116.4122, {
        metros: [{ name: "地铁2号线", lineNo: "2号线", color: "60,120,220" }],
      }),
      station(7, "sim-bj-st-52-7", "东单", 39.9082, 116.4122),
      station(8, "sim-bj-st-52-8", "王府井", 39.9152, 116.4062),
      station(9, "sim-bj-st-52-9", "天安门东", 39.9142, 116.3988),
      station(10, "sim-bj-st-52-10", "西单", 39.9122, 116.3722),
      station(11, "sim-bj-st-52-11", "西直门", 39.9402, 116.3522, {
        physicalStId: "sim-hub-xzm", namesakeStId: "sim-hub-xzm-n1",
        metros: [
          { name: "地铁2号线", lineNo: "2号线", color: "60,120,220" },
          { name: "地铁4号线", lineNo: "4号线", color: "60,190,160" },
        ],
      }),
    ],
  },
  {
    cityId: "027",
    lineId: "sim-bj-52r", name: "52路", lineNo: "simbj52", direction: 1,
    startSn: "西直门", endSn: "平乐园",
    firstTime: "05:40", lastTime: "22:40", price: "2元", stationsNum: 11,
    reverseLineId: "sim-bj-52",
    stations: [],
  },
  // ---------- 杭州 ----------
  {
    cityId: "155",
    lineId: "sim-hz-k1", name: "K1路", lineNo: "simhzk1", direction: 0,
    startSn: "城站火车站", endSn: "黄龙旅游集散中心",
    firstTime: "05:30", lastTime: "22:00", price: "2元", stationsNum: 10,
    reverseLineId: "sim-hz-k1r",
    stations: [
      station(1, "sim-hz-st-k1-1", "城站火车站", 30.2432, 120.1788, {
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      }),
      station(2, "sim-hz-st-k1-2", "市三医院", 30.2482, 120.1702),
      station(3, "sim-hz-st-k1-3", "吴山广场", 30.2412, 120.1622),
      station(4, "sim-hz-st-k1-4", "清波门", 30.2372, 120.1542),
      station(5, "sim-hz-st-k1-5", "净寺", 30.2322, 120.1422),
      station(6, "sim-hz-st-k1-6", "苏堤", 30.2282, 120.1322),
      station(7, "sim-hz-st-k1-7", "玉泉", 30.2322, 120.1222),
      station(8, "sim-hz-st-k1-8", "浙大玉泉", 30.2362, 120.1182),
      station(9, "sim-hz-st-k1-9", "黄龙洞", 30.2402, 120.1142),
      station(10, "sim-hz-st-k1-10", "黄龙旅游集散中心", 30.2432, 120.1102, {
        physicalStId: "sim-hub-hl", namesakeStId: "sim-hub-hl-n1",
      }),
    ],
  },
  {
    cityId: "155",
    lineId: "sim-hz-k1r", name: "K1路", lineNo: "simhzk1", direction: 1,
    startSn: "黄龙旅游集散中心", endSn: "城站火车站",
    firstTime: "05:40", lastTime: "22:10", price: "2元", stationsNum: 10,
    reverseLineId: "sim-hz-k1",
    stations: [],
  },
];

// 枢纽定义（供 stop_detail 多站台展开）
const HUBS = {
  "sim-hub-sjz-xb": {
    physicalStId: "sim-hub-sjz-xb", namesakeStId: "sim-hub-sjz-xb-n1", sn: "新百广场",
    platforms: [
      {
        sId: "sim-sjz-st-1-3", sn: "新百广场（站台A）", lat: 38.0489, lng: 114.4831,
        distance: 40, note: "近中山路侧", lines: ["sim-sjz-1"],
        metros: [
          { name: "地铁1号线", lineNo: "1号线", color: "228,44,44" },
          { name: "地铁3号线", lineNo: "3号线", color: "240,190,60" },
        ],
      },
      {
        sId: "sim-sjz-st-5-5", sn: "新百广场（站台B）", lat: 38.0492, lng: 114.4828,
        distance: 95, note: "近中华大街侧", lines: ["sim-sjz-5"],
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      },
    ],
  },
  "sim-hub-sjz-bgsc": {
    physicalStId: "sim-hub-sjz-bgsc", namesakeStId: "sim-hub-sjz-bgsc-n1", sn: "北国商城",
    platforms: [
      {
        sId: "sim-sjz-st-1-4", sn: "北国商城（站台A）", lat: 38.0442, lng: 114.5062,
        distance: 30, note: "1路候车", lines: ["sim-sjz-1"],
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      },
      {
        sId: "sim-sjz-st-5-4", sn: "北国商城（站台B）", lat: 38.0445, lng: 114.5068,
        distance: 80, note: "5路候车", lines: ["sim-sjz-5"],
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      },
    ],
  },
  "sim-hub-sjz-hcz": {
    physicalStId: "sim-hub-sjz-hcz", namesakeStId: "sim-hub-sjz-hcz-n1", sn: "火车站",
    platforms: [
      {
        sId: "sim-sjz-st-1-1", sn: "火车站（站台A）", lat: 38.0462, lng: 114.4886,
        distance: 50, note: "东广场公交枢纽", lines: ["sim-sjz-1"],
        metros: [{ name: "地铁3号线", lineNo: "3号线", color: "240,190,60" }],
      },
      {
        sId: "sim-sjz-st-5-9", sn: "火车站（站台B）", lat: 38.0458, lng: 114.4892,
        distance: 120, note: "西广场候车", lines: ["sim-sjz-5"],
        metros: [{ name: "地铁3号线", lineNo: "3号线", color: "240,190,60" }],
      },
    ],
  },
  "sim-hub-rmgc": HUB_RMGC,
  "sim-hub-sihui": {
    physicalStId: "sim-hub-sihui", namesakeStId: "sim-hub-sihui-n1", sn: "四惠站",
    platforms: [
      {
        sId: "sim-bj-st-1-14", sn: "四惠站（站台A）", lat: 39.9082, lng: 116.4882,
        distance: 40, note: "1路候车", lines: ["sim-bj-1"],
        metros: [{ name: "地铁1号线", lineNo: "1号线", color: "228,44,44" }],
      },
      {
        sId: "sim-bj-st-sihui-b", sn: "四惠站（站台B）", lat: 39.9088, lng: 116.4892,
        distance: 110, note: "郊区线候车", lines: ["sim-bj-52"],
        metros: [{ name: "地铁八通线", lineNo: "八通线", color: "228,44,44" }],
      },
    ],
  },
  "sim-hub-xzm": {
    physicalStId: "sim-hub-xzm", namesakeStId: "sim-hub-xzm-n1", sn: "西直门",
    platforms: [
      {
        sId: "sim-bj-st-52-11", sn: "西直门（站台A）", lat: 39.9402, lng: 116.3522,
        distance: 50, note: "52路候车", lines: ["sim-bj-52"],
        metros: [
          { name: "地铁2号线", lineNo: "2号线", color: "60,120,220" },
          { name: "地铁4号线", lineNo: "4号线", color: "60,190,160" },
        ],
      },
      {
        sId: "sim-bj-st-xzm-b", sn: "西直门（站台B）", lat: 39.9408, lng: 116.3532,
        distance: 130, note: "近北站房", lines: [],
        metros: [{ name: "地铁13号线", lineNo: "13号线", color: "240,190,60" }],
      },
    ],
  },
  "sim-hub-hl": {
    physicalStId: "sim-hub-hl", namesakeStId: "sim-hub-hl-n1", sn: "黄龙旅游集散中心",
    platforms: [
      {
        sId: "sim-hz-st-k1-10", sn: "黄龙集散中心（站台A）", lat: 30.2432, lng: 120.1102,
        distance: 30, note: "K1路候车", lines: ["sim-hz-k1"],
        metros: [],
      },
    ],
  },
};

// ---------- 运行时状态 ----------

const state = {
  buses: [],       // 全部在途车辆
  tickCount: 0,
  started: false,
};

const PLATE_PREFIX = { "053": "冀A", "034": "沪A", "027": "京A", "155": "浙A" };

function buildReverseStations(line) {
  const rev = LINES.find((l) => l.lineId === line.reverseLineId);
  if (!rev || rev.stations.length) return;
  const src = line.stations;
  rev.stations = src
    .slice()
    .reverse()
    .map((s, i) => ({
      ...s,
      order: i + 1,
      sId: s.sId.endsWith("r") ? s.sId : `${s.sId}r`,
    }));
}

function makePlate(cityId, seq) {
  const prefix = PLATE_PREFIX[cityId] || "沪A";
  const letters = "ABCDEFGHJKLMNPQRSTUVWXYZ";
  const letter = letters[seq % letters.length];
  const num = 1000 + ((seq * 137) % 8999);
  return `${prefix}·${letter}${num}`;
}

function init() {
  if (state.started) return;
  state.started = true;

  for (const line of LINES) {
    if (line.direction === 0) buildReverseStations(line);
  }

  let seq = 0;
  for (const line of LINES) {
    if (!line.stations.length) continue;
    const n = line.stations.length;
    const busCount = n > 12 ? 5 : n > 9 ? 4 : 3;
    for (let i = 0; i < busCount; i++) {
      const progress = (i / busCount) * (n - 1) + Math.random() * 0.6;
      state.buses.push({
        busId: `sim-bus-${line.lineId}-${i}`,
        lineId: line.lineId,
        cityId: line.cityId,
        licence: makePlate(line.cityId, seq++),
        progress: Math.min(progress, n - 1.01),
        speedKmh: 18 + Math.random() * 22,
        capacity: Math.floor(Math.random() * 3),
        dir: 1,
      });
    }
  }
}

function tick() {
  if (!state.started) init();
  state.tickCount++;
  for (const b of state.buses) {
    const line = LINES.find((l) => l.lineId === b.lineId);
    if (!line || !line.stations.length) continue;
    const n = line.stations.length;
    const kmh = b.speedKmh;
    // 每秒推进的站序数：速度换算成 m/s 后除以站距
    const deltaStopsPerSec = kmh / 3.6 / GAP_M;
    b.progress += deltaStopsPerSec;
    if (b.progress >= n - 1 + 0.999) {
      b.progress = 0.02; // 折返/循环
      b.capacity = Math.floor(Math.random() * 3);
      b.speedKmh = 18 + Math.random() * 22;
    }
    // 缓慢波动速度
    if (state.tickCount % 7 === 0) {
      b.speedKmh = Math.max(12, Math.min(42, b.speedKmh + (Math.random() - 0.5) * 4));
    }
  }
}

function nearestStopInfo(b, targetOrder) {
  const line = LINES.find((l) => l.lineId === b.lineId);
  const n = line.stations.length;
  const stopsAway = targetOrder - 1 - b.progress; // 距目标站的站序数
  const distanceToWait = Math.max(0, Math.round(stopsAway * GAP_M));
  const speedMs = b.speedKmh / 3.6;
  const travelTime = stopsAway > 0 ? Math.round(distanceToWait / Math.max(speedMs, 1)) : -1;
  return { stopsAway, distanceToWait, travelTime, n };
}

function busToLean(b, targetOrder) {
  const line = LINES.find((l) => l.lineId === b.lineId);
  const n = line.stations.length;
  const idx = Math.min(Math.floor(b.progress), n - 1);
  const frac = b.progress - idx;
  const s0 = line.stations[idx];
  const s1 = line.stations[Math.min(idx + 1, n - 1)];
  const lat = s0.wgsLat + (s1.wgsLat - s0.wgsLat) * frac;
  const lng = s0.wgsLng + (s1.wgsLng - s0.wgsLng) * frac;
  const info = nearestStopInfo(b, targetOrder ?? line.stations.length);
  const now = Date.now();
  let eta = null;
  if (info.travelTime >= 0) {
    const mins = Math.round(info.travelTime / 60);
    eta = {
      travelTime: info.travelTime,
      arrivalTime: now + info.travelTime * 1000,
      displayTime: mins <= 0 ? "即将到站" : `${mins} 分钟`,
    };
  }
  return {
    busId: b.busId,
    licence: b.licence,
    order: idx + 1,
    progress: +b.progress.toFixed(2),
    lat: +lat.toFixed(6),
    lng: +lng.toFixed(6),
    speed: +b.speedKmh.toFixed(1),
    capacity: b.capacity,
    distanceToWaitStn: info.distanceToWait,
    stopsAway: +info.stopsAway.toFixed(1),
    nextStop: s1.sn,
    eta,
  };
}

// ---------- 查询接口（与真实通道同形） ----------

function getCityList() {
  return { cities: CITIES };
}

// ---------- 地名（POI）数据：用于「地名 → 附近线路」 ----------

const POIS = [
  // 石家庄
  { cityId: "053", name: "人民广场", address: "中山东路", district: "长安区", lat: 38.0427, lng: 114.5108 },
  { cityId: "053", name: "北国商城", address: "中山东路188号", district: "长安区", lat: 38.0442, lng: 114.5062 },
  { cityId: "053", name: "新百广场", address: "中山西路139号", district: "桥西区", lat: 38.0489, lng: 114.4831 },
  { cityId: "053", name: "石家庄站", address: "京广西街", district: "桥西区", lat: 38.0462, lng: 114.4786 },
  { cityId: "053", name: "河北博物院", address: "东大街4号", district: "长安区", lat: 38.0412, lng: 114.5183 },
  { cityId: "053", name: "万达广场", address: "建华南大街", district: "裕华区", lat: 38.0281, lng: 114.5231 },
  { cityId: "053", name: "正定古城", address: "常山东路", district: "正定县", lat: 38.1446, lng: 114.5688 },
  { cityId: "053", name: "河北师大", address: "南二环东路20号", district: "裕华区", lat: 38.0189, lng: 114.5201 },
  // 上海
  { cityId: "034", name: "人民广场", address: "西藏中路", district: "黄浦区", lat: 31.2304, lng: 121.4737 },
  { cityId: "034", name: "陆家嘴", address: "世纪大道", district: "浦东新区", lat: 31.2354, lng: 121.4977 },
  { cityId: "034", name: "外滩", address: "中山东一路", district: "黄浦区", lat: 31.2401, lng: 121.4905 },
  { cityId: "034", name: "徐家汇", address: "漕溪北路", district: "徐汇区", lat: 31.1952, lng: 121.4372 },
  { cityId: "034", name: "静安寺", address: "南京西路", district: "静安区", lat: 31.2247, lng: 121.4453 },
  // 北京
  { cityId: "027", name: "天安门", address: "东长安街", district: "东城区", lat: 39.9087, lng: 116.3975 },
  { cityId: "027", name: "王府井", address: "王府井大街", district: "东城区", lat: 39.9152, lng: 116.4062 },
  { cityId: "027", name: "西单", address: "西单北大街", district: "西城区", lat: 39.9122, lng: 116.3722 },
  { cityId: "027", name: "国贸", address: "建国门外大街", district: "朝阳区", lat: 39.9082, lng: 116.4612 },
  // 杭州
  { cityId: "155", name: "西湖", address: "龙井路", district: "西湖区", lat: 30.2322, lng: 120.1422 },
  { cityId: "155", name: "武林广场", address: "体育场路", district: "拱墅区", lat: 30.2762, lng: 120.1642 },
  { cityId: "155", name: "城站火车站", address: "环城东路", district: "上城区", lat: 30.2432, lng: 120.1788 },
];

function search(cityId, keyword) {
  init();
  const q = String(keyword || "").trim();
  const linesOut = [];
  const stationsOut = [];

  // 线路按 lineNo 分组（含双向）
  const groupMap = new Map();
  for (const line of LINES) {
    if (line.cityId !== cityId) continue;
    const tokens = toPinyinTokens(line.name + line.startSn + line.endSn);
    const score = Math.max(
      matchScore(q, tokens, line.name + " " + line.startSn + " " + line.endSn),
      matchScore(q, toPinyinTokens(line.name), line.name),
    );
    // 数字线路名：71 匹配 71路
    const numHit = /^\d+$/.test(q) && line.name.replace(/[^\d]/g, "") === q;
    if (score <= 0 && !numHit) continue;
    let g = groupMap.get(line.lineNo);
    if (!g) {
      g = {
        name: line.name, lineNo: line.lineNo, isSubway: false,
        directions: [], lineId: line.lineId, direction: line.direction,
        startSn: line.startSn, endSn: line.endSn,
        _score: Math.max(score, numHit ? 90 : 0),
      };
      groupMap.set(line.lineNo, g);
      linesOut.push(g);
    }
    g.directions.push({
      direction: line.direction, lineId: line.lineId,
      startSn: line.startSn, endSn: line.endSn,
    });
    if (line.direction === 0) {
      g.lineId = line.lineId; g.direction = 0;
      g.startSn = line.startSn; g.endSn = line.endSn;
    }
  }

  // 站点
  const seen = new Set();
  for (const line of LINES) {
    if (line.cityId !== cityId || !line.stations.length) continue;
    for (const st of line.stations) {
      if (seen.has(st.sId)) continue;
      const tokens = toPinyinTokens(st.sn);
      const score = matchScore(q, tokens, st.sn);
      if (score <= 0) continue;
      seen.add(st.sId);
      stationsOut.push({
        sId: st.sId, sn: st.sn, lat: st.wgsLat, lng: st.wgsLng, gpsType: "wgs",
        physicalStId: st.physicalStId, namesakeStId: st.namesakeStId,
        isSubway: false, _score: score,
      });
    }
  }

  // 地名（POI）
  const poisOut = [];
  for (const p of POIS) {
    if (p.cityId !== cityId) continue;
    const s = matchScore(q, toPinyinTokens(p.name), p.name);
    if (s > 0) poisOut.push({ ...p, gpsType: "gcj", _score: s });
  }
  poisOut.sort((a, b) => b._score - a._score);

  linesOut.sort((a, b) => b._score - a._score);
  stationsOut.sort((a, b) => b._score - a._score);

  return {
    highlightKey: q,
    lines: linesOut.map(({ _score, ...g }) => g),
    stations: stationsOut.map(({ _score, ...s }) => s),
    pois: poisOut.map(({ _score, ...p }) => p),
  };
}

function getLineDetail(cityId, lineId, targetOrder) {
  init();
  const line = LINES.find((l) => l.lineId === lineId && l.cityId === cityId);
  if (!line || !line.stations.length) return { empty: true, hint: "模拟引擎中不存在该线路" };

  const tgt = targetOrder || line.stations.length;
  const buses = state.buses
    .filter((b) => b.lineId === lineId)
    .map((b) => busToLean(b, tgt))
    .sort((a, b) => a.distanceToWaitStn - b.distanceToWaitStn);

  const rev = LINES.find((l) => l.lineId === line.reverseLineId);

  return {
    line: {
      lineId: line.lineId, name: line.name, lineNo: line.lineNo,
      direction: line.direction, startSn: line.startSn, endSn: line.endSn,
      firstTime: line.firstTime, lastTime: line.lastTime,
      price: line.price, stationsNum: line.stationsNum,
    },
    stations: line.stations.map((s) => ({
      order: s.order, sId: s.sId, sn: s.sn,
      wgsLat: s.wgsLat, wgsLng: s.wgsLng,
      physicalStId: s.physicalStId, namesakeStId: s.namesakeStId,
      metros: s.metros || [],
    })),
    buses,
    reverseDirection: rev
      ? {
          lineId: rev.lineId, startSn: rev.startSn, endSn: rev.endSn,
          firstTime: rev.firstTime, lastTime: rev.lastTime, price: rev.price,
        }
      : null,
    targetOrder: tgt,
    preArrivalTime: buses[0]?.eta?.displayTime,
  };
}

function getLineRealtime(cityId, lineId, targetOrder) {
  init();
  const detail = getLineDetail(cityId, lineId, targetOrder);
  if (detail.empty) return detail;
  return {
    line: {
      lineId: detail.line.lineId, name: detail.line.name,
      direction: detail.line.direction, endSn: detail.line.endSn,
    },
    targetOrder: detail.targetOrder,
    realData: false,
    buses: detail.buses,
    note: "模拟引擎按速度与站距推算 ETA；真实接口仅对最近车辆给出到站预测。",
  };
}

function getLineRoute(cityId, lineId) {
  init();
  const line = LINES.find((l) => l.lineId === lineId && l.cityId === cityId);
  if (!line || !line.stations.length) return { pointCount: 0, stopCount: 0, points: [] };
  // 沿站序插值出折线
  const points = [];
  for (let i = 0; i < line.stations.length - 1; i++) {
    const a = line.stations[i];
    const b = line.stations[i + 1];
    points.push({ lat: a.wgsLat, lng: a.wgsLng, stopOrder: a.order });
    for (let t = 1; t < 4; t++) {
      const f = t / 4;
      points.push({
        lat: +(a.wgsLat + (b.wgsLat - a.wgsLat) * f).toFixed(6),
        lng: +(a.wgsLng + (b.wgsLng - a.wgsLng) * f).toFixed(6),
      });
    }
  }
  const last = line.stations[line.stations.length - 1];
  points.push({ lat: last.wgsLat, lng: last.wgsLng, stopOrder: last.order });
  return {
    pointCount: points.length,
    stopCount: line.stations.length,
    points,
  };
}

function lineBrief(lineId, targetOrder) {
  const line = LINES.find((l) => l.lineId === lineId);
  if (!line) return null;
  const buses = state.buses
    .filter((b) => b.lineId === lineId)
    .map((b) => {
      const lean = busToLean(b, targetOrder || line.stations.length);
      return {
        busId: lean.busId, order: lean.order,
        arrivalTime: lean.eta ? lean.eta.arrivalTime : -1,
        travelTime: lean.eta ? lean.eta.travelTime : -1,
        distanceToDest: lean.distanceToWaitStn,
        capacity: lean.capacity,
      };
    })
    .sort((a, b) => a.travelTime - b.travelTime);
  return {
    lineId: line.lineId, name: line.name, direction: line.direction,
    startSn: line.startSn, endSn: line.endSn,
    firstTime: line.firstTime, lastTime: line.lastTime, price: line.price,
    targetOrder: targetOrder || line.stations.length,
    targetStationId: line.stations[(targetOrder || line.stations.length) - 1]?.sId,
    buses,
  };
}

function getStopDetail(cityId, physicalStId, namesakeStId) {
  init();
  const hub = HUBS[physicalStId];
  if (!hub) {
    // 无枢纽定义：按单站台返回（找出该 sId 所属线路）
    for (const line of LINES) {
      if (line.cityId !== cityId) continue;
      const st = line.stations.find((s) => s.sId === physicalStId || s.physicalStId === physicalStId);
      if (st) {
        return {
          stations: [{
            sId: st.sId, sn: st.sn, lat: st.wgsLat, lng: st.wgsLng,
            lines: [lineBrief(line.lineId, st.order)].filter(Boolean),
            metros: st.metros || [],
          }],
        };
      }
    }
    return { stations: [] };
  }

  return {
    stations: hub.platforms.map((p) => ({
      sId: p.sId,
      sn: p.sn,
      lat: p.lat,
      lng: p.lng,
      distance: p.distance,
      note: p.note,
      lines: p.lines.map((lid) => {
        const line = LINES.find((l) => l.lineId === lid);
        const st = line?.stations.find((s) => s.sId === p.sId);
        return lineBrief(lid, st?.order || line?.stations.length);
      }).filter(Boolean),
      metros: p.metros || [],
    })),
  };
}

function getNearby(cityId, lat, lng, limit = 5) {
  init();
  const rows = [];
  for (const line of LINES) {
    if (line.cityId !== cityId || !line.stations.length) continue;
    for (const st of line.stations) {
      const d = Math.hypot((st.wgsLat - lat) * 111000, (st.wgsLng - lng) * 95000);
      rows.push({ st, line, d });
    }
  }
  rows.sort((a, b) => a.d - b.d);
  const picked = [];
  const seen = new Set();
  for (const r of rows) {
    const key = r.st.sn;
    if (seen.has(key)) continue;
    seen.add(key);
    picked.push(r);
    if (picked.length >= limit) break;
  }
  return {
    stops: picked.map(({ st, d }) => ({
      sId: st.sId,
      sn: st.sn,
      distance: Math.round(d),
      isSubway: false,
      physicalStId: st.physicalStId,
      namesakeStId: st.namesakeStId,
      lines: LINES.filter((l) => l.cityId === cityId && l.stations.some((s) => s.sId === st.sId))
        .map((l) => lineBrief(l.lineId, l.stations.find((s) => s.sId === st.sId)?.order))
        .filter(Boolean),
      subwayLines: (st.metros || []).map((m) => ({
        name: m.name, shortName: m.lineNo, color: m.color,
        directions: [{ destName: "双方向", firstTime: "05:30", lastTime: "23:30" }],
      })),
    })),
  };
}

function getTimetable(cityId, lineId) {
  const line = LINES.find((l) => l.lineId === lineId && l.cityId === cityId);
  if (!line) return { line: null, timeTableType: 2, mode: "interval", timetable: null };
  return {
    line: {
      lineId: line.lineId, name: line.name, direction: line.direction,
      startSn: line.startSn, endSn: line.endSn,
    },
    timeTableType: 2,
    mode: "interval",
    timetable: null,
    note: `首班 ${line.firstTime} / 末班 ${line.lastTime}，固定间隔发车。`,
  };
}

  return {
  init,
  tick,
  getCityList,
  search,
  getLineDetail,
  getLineRealtime,
  getLineRoute,
  getStopDetail,
  getNearby,
  getTimetable,
  _state: state,
};
});
