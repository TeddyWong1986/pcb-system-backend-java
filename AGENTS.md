# PCB Lead Intelligence Java 后端任务入口

当用户输入 `J00`～`J25`、`执行 Jxx` 或 `继续 Jxx`，读取 [Java 后端开发任务书](api-integration/JAVA-IMPLEMENTATION-TASKS.md) 的全局规则、现状、目录、完成标准和对应任务，再读该任务列出的材料。一次只执行用户指定的任务。重复编号先查进度并接着做。按任务书更新进度与测试报告，完成后等待用户给出下一个编号。用户未指定编号时按其当前请求工作。
