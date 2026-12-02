// 常用地名拼音索引（联想层）
// 仅用于「拼音 → 中文名」提示；点击后按中文名走真实接口取数据。

const HOT_PLACES = [
  // 北京
  { cityId: "027", name: "天安门", type: "stop" },
  { cityId: "027", name: "王府井", type: "stop" },
  { cityId: "027", name: "西单", type: "stop" },
  { cityId: "027", name: "东单", type: "stop" },
  { cityId: "027", name: "国贸", type: "stop" },
  { cityId: "027", name: "中关村", type: "stop" },
  { cityId: "027", name: "西直门", type: "stop" },
  { cityId: "027", name: "东直门", type: "stop" },
  { cityId: "027", name: "北京站", type: "stop" },
  { cityId: "027", name: "北京南站", type: "stop" },
  { cityId: "027", name: "首都机场", type: "stop" },
  { cityId: "027", name: "颐和园", type: "stop" },
  { cityId: "027", name: "圆明园", type: "stop" },
  { cityId: "027", name: "前门", type: "stop" },
  { cityId: "027", name: "公主坟", type: "stop" },
  // 上海
  { cityId: "034", name: "人民广场", type: "stop" },
  { cityId: "034", name: "陆家嘴", type: "stop" },
  { cityId: "034", name: "南京路", type: "stop" },
  { cityId: "034", name: "静安寺", type: "stop" },
  { cityId: "034", name: "徐家汇", type: "stop" },
  { cityId: "034", name: "虹桥火车站", type: "stop" },
  { cityId: "034", name: "上海火车站", type: "stop" },
  { cityId: "034", name: "外滩", type: "stop" },
  { cityId: "034", name: "豫园", type: "stop" },
  { cityId: "034", name: "五角场", type: "stop" },
  { cityId: "034", name: "中山公园", type: "stop" },
  { cityId: "034", name: "世纪公园", type: "stop" },
  { cityId: "034", name: "张江高科", type: "stop" },
  { cityId: "034", name: "莘庄", type: "stop" },
  { cityId: "034", name: "七宝", type: "stop" },
  // 广州
  { cityId: "040", name: "体育西路", type: "stop" },
  { cityId: "040", name: "珠江新城", type: "stop" },
  { cityId: "040", name: "广州塔", type: "stop" },
  { cityId: "040", name: "广州东站", type: "stop" },
  { cityId: "040", name: "广州南站", type: "stop" },
  { cityId: "040", name: "北京路", type: "stop" },
  { cityId: "040", name: "上下九", type: "stop" },
  // 深圳
  { cityId: "014", name: "世界之窗", type: "stop" },
  { cityId: "014", name: "车公庙", type: "stop" },
  { cityId: "014", name: "会展中心", type: "stop" },
  { cityId: "014", name: "罗湖口岸", type: "stop" },
  { cityId: "014", name: "福田口岸", type: "stop" },
  { cityId: "014", name: "深圳北站", type: "stop" },
  { cityId: "014", name: "宝安机场", type: "stop" },
  // 杭州
  { cityId: "155", name: "西湖", type: "stop" },
  { cityId: "155", name: "龙翔桥", type: "stop" },
  { cityId: "155", name: "武林广场", type: "stop" },
  { cityId: "155", name: "火车东站", type: "stop" },
  { cityId: "155", name: "城站火车站", type: "stop" },
  { cityId: "155", name: "黄龙", type: "stop" },
  // 石家庄
  { cityId: "053", name: "新百广场", type: "stop" },
  { cityId: "053", name: "北国商城", type: "stop" },
  { cityId: "053", name: "火车站", type: "stop" },
  { cityId: "053", name: "石家庄站", type: "stop" },
  { cityId: "053", name: "解放广场", type: "stop" },
  { cityId: "053", name: "博物院", type: "stop" },
  { cityId: "053", name: "万达广场", type: "stop" },
  { cityId: "053", name: "正定古城", type: "stop" },
  { cityId: "053", name: "世纪公园", type: "stop" },
  { cityId: "053", name: "河北师大", type: "stop" },
  { cityId: "053", name: "裕华路", type: "stop" },
  { cityId: "053", name: "中山路", type: "stop" },
  // 成都
  { cityId: "028", name: "春熙路", type: "stop" },
  { cityId: "028", name: "天府广场", type: "stop" },
  { cityId: "028", name: "宽窄巷子", type: "stop" },
  { cityId: "028", name: "锦里", type: "stop" },
  { cityId: "028", name: "成都东站", type: "stop" },
  // 其他热门
  { cityId: "0571", name: "西安北站", type: "stop" },
  { cityId: "0021", name: "中山陵", type: "stop" },
  { cityId: "023", name: "解放碑", type: "stop" },
  { cityId: "010", name: "星海广场", type: "stop" },
];

const { toPinyinTokens, matchScore } = require("../public/pinyin");

const INDEXED = HOT_PLACES.map((p) => ({
  ...p,
  _t: toPinyinTokens(p.name),
}));

const CITY_NAMES = {
  "027": "北京", "034": "上海", "040": "广州", "014": "深圳",
  "155": "杭州", "028": "成都", "0571": "西安", "0021": "南京",
  "023": "重庆", "010": "大连", "053": "石家庄",
};

// 跨城市联想：返回带城市标注的候选，点击后按中文名搜索
function suggest(cityId, query) {
  const rows = [];
  for (const p of INDEXED) {
    const s = matchScore(query, p._t, p.name);
    if (s > 0) {
      rows.push({
        name: p.name,
        type: p.type,
        cityId: p.cityId,
        cityName: CITY_NAMES[p.cityId] || "",
        inCurrentCity: p.cityId === cityId,
        _score: s + (p.cityId === cityId ? 5 : 0),
      });
    }
  }
  rows.sort((a, b) => b._score - a._score);
  return rows.slice(0, 8);
}

module.exports = { suggest, HOT_PLACES };
