================================================================================
 eda  PoC 部署包
 目的：在装有 DOORS 的机器上把整库数据导出并落库，确认五类数据是否拿到
================================================================================

--------------------------------------------------------------------------------
 零、先确认部署形态（决定你跑哪些脚本）
--------------------------------------------------------------------------------
  【硬约束】整库导出那一步（DXL）只能在 Windows 上做 —— DOORS 9.6 没有
  Linux/macOS 客户端，doors.exe 是 Windows 程序。服务本身是跨平台的。

  形态 A：服务与 DOORS 在同一台 Windows 机器（最常见）
      用：windows\1-start.bat -> windows\2-export.bat -> windows\3-report.bat

  形态 B：服务在 Linux/macOS，DOORS 在另一台 Windows 机器
      Linux/macOS 侧：linux\start.sh（起服务） -> linux\report.sh（看结果）
      Windows 侧：windows\0-prepare-scripts.bat（取脚本）
                  windows\2-export.bat（导出并上传到服务的地址）
      注意：Windows 侧 conf\doors-env.bat 里把 EDA_SERVICE_HOST 指向服务所在机器。

  形态 C：服务在 Windows，DOORS 在另一台 Windows 机器
      与形态 B 相同，只是 start 用 windows\1-start.bat、目标地址指向本机。

  不确定时：按形态 A 走。

--------------------------------------------------------------------------------
 一、包里有什么
--------------------------------------------------------------------------------
  app\eda.jar   服务本体（DXL 脚本已打进这个 jar，不需要另外拷脚本）
  conf\application.yml        服务配置（PostgreSQL 连接、端口、开关）  <== 需要你检查
  conf\application-h2.yml     备选配置：内嵌 H2 文件库（零安装）
  conf\doors-env.bat          DOORS 配置（doors.exe 路径、账号、服务地址）<== 需要你填写

  windows\                    在 Windows 机器上用的脚本（CRLF）
    1-start.bat                 启动服务（前台运行，关窗口即停）
    0-prepare-scripts.bat       仅当服务不在本机时用：从 jar 取渲染好的 DXL 脚本
    2-export.bat                整库导出并上传入库（DXL 只能在 Windows 上跑）
    3-report.bat                查看数据条数
    tools\preflight.ps1         启动前检查（Java / jar / 数据库真实登录）
    tools\report.ps1            3-report.bat 用到的报表脚本
    tools\read-config.bat       从 application.yml 读端口，推出服务地址

  linux\                      在 Linux / macOS 机器上用的脚本（LF，已带可执行位）
    start.sh                    启动服务（前台运行，Ctrl+C 停）
    upload.sh                   上传一份已有的 snapshot_db.zip 给服务
    report.sh                   查看数据条数
    tools\preflight.sh          启动前检查
    tools\config.sh             从 application.yml 读端口，推出服务地址

  work\                       运行时目录（提取出来的脚本、快照、上传暂存、H2 数据）

  没有服务、没有守护进程、没有定时任务：关掉窗口/终端就彻底停止，不留后台残留。

--------------------------------------------------------------------------------
 二、前置条件
--------------------------------------------------------------------------------
  1) Java 17（命令行 java -version 应显示 17.x）
  2) 本机已安装 DOORS 9.6 客户端，且有一个能读库的账号
  3) 数据库：
     - 默认 PostgreSQL，四项连接参数需按现场填写；库必须【已存在】
     - 现场没有 PG 或暂时连不上：用内嵌 H2（见【文件 2】的备选说明），不需要安装任何东西

--------------------------------------------------------------------------------
 三、需要修改的配置（两个文件，各管各的、不重复）
--------------------------------------------------------------------------------
  【分工原则】同一个值只出现在一个文件里，不会让你"改了这个忘了那个"。

     conf\application.yml   <-  服务侧（服务自己读，脚本也读它的端口）
         server.port                  服务端口（导出/报表脚本会读这里）
         spring.datasource.*          PostgreSQL 连接
         eda.dxl.dir                  DXL 脚本目录（一般不用改）
         eda.schedule.enabled         定时任务开关（保持 false）
         eda.debug-endpoints.enabled  调试端点开关（投产前改 false）

     conf\doors-env.bat     <-  DOORS 侧（只有 cmd 批处理用得到）
         EDA_DOORS_EXE                doors.exe 完整路径
         EDA_DOORS_USER               有读权限的 DOORS 账号
         EDA_DOORS_PASSWORD           该账号密码
         EDA_SERVICE_HOST             服务在哪台机器（跨机部署才要改）

  【为什么 DOORS 账号不在 application.yml 里】
    整库导出是 windows\2-export.bat 调本机 doors.exe 完成的，那个账号只在
    cmd 侧用得到；服务里的 Java 连接器在 PoC 中止了（eda.doors.enabled=false），
    读了也用不上。两边都放一份，只会让人填错文件。

  【文件 1】conf\doors-env.bat      （纯 ASCII，用记事本改没问题）
    必须改 3 项：
      EDA_DOORS_EXE        doors.exe 的完整路径
                           例：C:\Program Files\IBM\Rational\DOORS\9.6\bin\doors.exe
      EDA_DOORS_USER       有读权限的 DOORS 账号
      EDA_DOORS_PASSWORD   该账号的密码

  【文件 2】conf\application.yml    （UTF-8，用记事本改没问题）
    数据库默认是 PostgreSQL，以下 4 项必须按现场填写：
      spring.datasource.url         例：jdbc:postgresql://127.0.0.1:5432/eda
      spring.datasource.username    库账号
      spring.datasource.password    库密码（默认 CHANGE_ME，必须改）
      spring.datasource.driver-class-name   保持 org.postgresql.Driver
      【重要】库必须【已存在】：服务只建表（执行 jar 内 db/schema.sql），不会建库。
              若还没有，先执行：CREATE DATABASE eda;
      【备选】现场没有 PostgreSQL 或连不上时：启动脚本加 h2 参数即可用内嵌库，
              不需要改任何文件、也不需要在机器上安装任何东西：
                  windows\1-start.bat h2
                  ./linux/start.sh h2
              （数据落在 work\db\；之后 PG 通了，去掉 h2 参数就切回去）
    其余按需检查：
      server.port          服务端口，默认 8090；若被占用就改（导出/报表脚本会自动跟随）

  【不要改的地方】
    work\dxl\ 下的 .dxl 脚本是由程序从 jar 提取并渲染出来的，每次启动都会重写。
    改它们没有意义；而且 .dxl 是 GBK 编码，用记事本保存会变成 UTF-8 并损坏中文，
    导致 DOORS 读不出脚本（且不报错）。需要改路径请只改上面两个配置文件。

--------------------------------------------------------------------------------
 四、部署步骤
--------------------------------------------------------------------------------
  第 1 步  解压到任意目录（建议不含中文和空格的路径），例如  D:\eda\poc

  第 2 步  编辑 conf\doors-env.bat，填好 doors.exe 路径与账号
            （若服务不在本机，还要把 EDA_SERVICE_HOST 改成服务所在机器的地址）
            并检查 conf\application.yml 的数据库连接

  第 3 步  双击 windows\1-start.bat
            它会先做启动前检查（Java 版本 / jar 是否存在 / 用真实凭据登录一次数据库），
            检查不通过会直接说明原因（比如 pg_hba 没放行、库不存在、密码不对），
            不会抛一堆看不懂的堆栈。
            看到 "Started EdaApplication" 即启动成功。
            该窗口会一直占用，请保持打开；同时它会自动把脚本提取到 work\dxl\。
            浏览器打开 http://127.0.0.1:8090 可以看数据页面。

  第 4 步  另开一个窗口，双击 windows\2-export.bat
            依次执行：枚举模块 -> 生成导出脚本 -> 导出 -> 打包 -> 上传入库。
            上传成功后服务会【自动】发起入库解析，不需要再手动触发。
            全程可能需要几分钟到几十分钟（取决于库大小）。

  第 5 步  双击 windows\3-report.bat
            打印五类数据的条数（或直接看网页）。

  【建议】第 4 步跑整库之前，先单独验一次基础通路：
            cd work\dxl
            run.bat ping.dxl
          应在同目录生成 ping.txt，内容含 "OK: ping written"。
          这样能把"DOORS 配置错"与"导出逻辑问题"分开排查。

--------------------------------------------------------------------------------
 五、数据存在哪里
--------------------------------------------------------------------------------
  （PostgreSQL 时数据在库里，不在本目录）
  work\db\              仅当切到 H2 备选时：数据库文件在这里
  work\snapshots\       不可变快照（导出原始产物，按内容寻址保存）
  work\drop\            上传的 zip 暂存
  work\dxl\             导出脚本与中间产物（part_*.txt / metadata.json / scope_list.txt）

  想彻底重来：关掉 1-start.bat 窗口，删除整个 work\ 目录，再重新 1-start.bat。

--------------------------------------------------------------------------------
 六、怎么判断"数据拿到了"
--------------------------------------------------------------------------------
  3-report.bat / report.sh 会打印这几项，逐项对照现场库的实际情况：
    Object    对象总数（以及其中已删 / 已改的数量）
    Attribute 属性条数 + 有属性的对象数
    Hierarchy 有父对象的对象数
    Link      出链 / 入链条数
    Baseline  基线条数
    View      视图条数
    Module    模块数
  同时打印模块清单、基线清单、视图清单，可与 DOORS 客户端里看到的对照。

  注意：0 不一定是失败。现场库若确实没有链接数据，Link 就是正常的 0。
  真正要警惕的是：模块数明显少于 DOORS 里看到的项目数，或 metadata.json 里
  出现 FAIL 行（2-export.bat 会单独列出失败模块）。

--------------------------------------------------------------------------------
 七、常见问题
--------------------------------------------------------------------------------
  Q: 启动前检查报 "no pg_hba.conf entry for host ..."
  A: 这是 PostgreSQL 服务器没放行你这台机器（与加密无关，也不需要加密）。
     连接顺序是：TCP 接入 -> 查 pg_hba.conf -> 认证 -> 查库，你卡在第二步，
     所以"库存在""密码对"在这一步都还轮不到。
     三种解法：
       a) 让 DBA 在 PG 服务器上追加一行（然后 SELECT pg_reload_conf();）：
            host  <库>  <用户>  <本机IP>/32  scram-sha-256
       b) PG 就在本机的话，把 url 的主机名改成 127.0.0.1（多数安装默认只放行 localhost）
       c) 先不管 PG：用内嵌 H2 把 DOORS 导出链路验通（1-start.bat h2）

  Q: 启动前检查报 "数据库登录失败 / 连不上 PostgreSQL"
  A: 依次看它给的三行自查提示（服务是否启动 / 端口 / 防火墙）。

  Q: 启动报 database "xxx" does not exist
  A: 库还没建。服务只建表不建库，请先执行 CREATE DATABASE xxx;

  Q: 2-export.bat 说 "DXL scripts not found"
  A: 脚本是启动时从 jar 里提取出来的。三种办法：
     - 服务在本机：先跑 windows\1-start.bat
     - 服务不在本机：先跑 windows\0-prepare-scripts.bat
     - Linux/macOS 上跑 linux/start.sh 也可以（但 DXL 仍需在 Windows 上执行）

  Q: 2-export.bat 说 ENUMERATE_FAILED
  A: 账号或密码不对，或 doors.exe 路径不对。先按第四节末尾的办法跑 run.bat ping.dxl。

  Q: 导出卡住不动
  A: 正常，整库逐个模块导出本身耗时。用任务管理器看 doors.exe 的 CPU 是否在工作。

  Q: 端口 8090 被占用
  A: 改 conf\application.yml 的 server.port 后重启即可 —— 导出/报表脚本会读这个端口
     自己推出服务地址，不需要同步改别处。

  Q: 想重复导出同一份数据
  A: 直接再跑 2-export.bat。内容未变时服务会复用已有快照，不会重复入库。

--------------------------------------------------------------------------------
 八、Linux 环境特别注意（与 Windows 的差异不只是脚本后缀）
--------------------------------------------------------------------------------
  1) 本包不装任何守护进程。需要它在你退出终端后继续活：
         nohup ./linux/start.sh > service.log 2>&1 &
         tmux new -s eda \; send-keys "./linux/start.sh" Enter
  2) 端口要放通（否则 Windows 的 DOORS 机器推不上来）：
         firewall-cmd --add-port=8090/tcp --permanent && firewall-cmd --reload
         ufw allow 8090/tcp
  3) SELinux（RHEL/CentOS）若为 enforcing，非标准端口会被挡：
         semanage port -a -t http_port_t -p tcp 8090
  4) Java 17：apt install openjdk-17-jre-headless / dnf install java-17-openjdk-headless
  5) 安装目录必须可写（work\ 下会写脚本/快照/上传暂存）。不可写时服务仍能启动，
     只是启动日志有一条 WARN 说脚本提取失败 —— 那时 Windows 侧的导出会找不到脚本。
  6) 不要拿 Windows 记事本编辑 linux\*.sh —— 会变成 CRLF，Linux 下报
     "bad interpreter: /usr/bin/env bash^M"。

--------------------------------------------------------------------------------
 九、已知限制
--------------------------------------------------------------------------------
  1) View 只同步视图名，取不到视图列定义（DOORS 9.6 DXL 的固有限制，已实测确认）。
  2) Baseline 只取模块级元数据（major/minor/suffix/人员/日期/备注），不做基线内容比对。
  3) 不含 Project / Baseline Set 层级的数据。
  4) 服务的「手动提交提取」接口一次只能导一个模块；整库请用 2-export.bat。
     （PoC 里该接口是关闭的：eda.doors.enabled=false）
  5) 手工造 zip 投递时，metadata.json 必须有 module 字段（整库为 "DATABASE"）——
     缺失会被拒绝并说明原因（这是刻意的：猜错范围会把其它模块全判成"已删除"）。
