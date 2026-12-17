@Entry
@Component
struct Index {
  @State count: number = 0;

  build() {
    Column({ space: 16 }) {
      Text('最小示例 HAP')
        .fontSize(22)
        .fontWeight(FontWeight.Bold)
      Text(`点击次数：${this.count}`)
        .fontSize(16)
      Button('点我')
        .onClick(() => { this.count += 1; })
    }
    .width('100%')
    .height('100%')
    .justifyContent(FlexAlign.Center)
  }
}
