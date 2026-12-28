<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as echarts from 'echarts/core'
import { LineChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

echarts.use([LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])

export interface ChartSeries {
  name: string
  data: Array<[number, number]>
}

const props = defineProps<{
  series: ChartSeries[]
  yAxisLabel?: string
  height?: string
}>()

const container = ref<HTMLDivElement | null>(null)
let chart: echarts.ECharts | null = null
let ro: ResizeObserver | null = null

const PALETTE = ['#f17463', '#f5f5f6', '#b35b4f', '#9ca3af', '#d95f4f', '#f59e0b']

function render(): void {
  if (!chart) return
  chart.setOption(
    {
      backgroundColor: 'transparent',
      animation: false,
      color: PALETTE,
      tooltip: {
        trigger: 'axis',
        backgroundColor: '#1b1b1d',
        borderColor: '#3d3d43',
        textStyle: { color: '#f5f5f6', fontSize: 12 }
      },
      legend: {
        top: 0,
        textStyle: { color: '#c4c4c9', fontSize: 11 }
      },
      grid: {
        left: 52,
        right: 18,
        top: 34,
        bottom: 28
      },
      xAxis: {
        type: 'time',
        axisLine: { lineStyle: { color: '#2c2c30' } },
        axisLabel: { color: '#8a8a92', fontSize: 11 },
        splitLine: { show: false }
      },
      yAxis: {
        type: 'value',
        name: props.yAxisLabel || '',
        nameTextStyle: { color: '#8a8a92', fontSize: 11 },
        axisLabel: { color: '#8a8a92', fontSize: 11 },
        splitLine: { lineStyle: { color: 'rgba(44, 44, 48, 0.85)' } }
      },
      series: props.series.map((s, idx) => ({
        name: s.name,
        type: 'line',
        showSymbol: s.data.length < 30,
        symbolSize: 5,
        smooth: 0.2,
        lineStyle: { width: 2 },
        areaStyle: {
          color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: `${PALETTE[idx % PALETTE.length]}33` },
            { offset: 1, color: `${PALETTE[idx % PALETTE.length]}02` }
          ])
        },
        data: s.data
      }))
    },
    true
  )
}

onMounted(() => {
  if (!container.value) return
  chart = echarts.init(container.value)
  render()
  ro = new ResizeObserver(() => chart?.resize())
  ro.observe(container.value)
})

watch(() => [props.series, props.yAxisLabel], render, { deep: true })

onBeforeUnmount(() => {
  ro?.disconnect()
  chart?.dispose()
  chart = null
})
</script>

<template>
  <div ref="container" :style="{ width: '100%', height: height || '320px' }"></div>
</template>
