# IBM Rational DOORS 系统概念与数据模型

## 1. 概述

IBM Rational DOORS（Dynamic Object-Oriented Requirements System）是一套以**需求管理和需求追踪**为核心的系统。

从系统数据模型角度，可以将 DOORS 理解为：

> **以 Module 为核心的结构化需求管理系统。Module 组织 Object，Object 承载需求内容和属性，Object 之间通过 Link 建立追踪关系；View 负责数据展示，Baseline 负责历史版本冻结。**

DOORS 的核心能力可以归纳为四个维度：

1. **Structure：结构组织**
2. **Content：需求内容**
3. **Traceability：需求追踪**
4. **Configuration：版本与配置管理**

---

# 2. DOORS 整体模型

```text
                         DOORS Database
                               │
                    ┌──────────┴──────────┐
                    │                     │
                 Project                Folder
                    │                     │
                    └──────────┬──────────┘
                               │
                             Module
                               │
              ┌────────────────┼────────────────┐
              │                │                │
         Object Tree         View           Baseline
              │                                │
              │                           Baseline Set
              │
        ┌─────┴─────┐
        │           │
     Object      Object
        │           │
        └─── Link ──┘
```

其中最核心的数据关系是：

```text
Module
  │
  └── Object
        │
        ├── Attribute
        ├── Parent / Child
        └── Link → Object
```

---

# 3. 核心概念

## 3.1 Database

Database 是 DOORS 的最外层数据空间。

可以理解为：

```text
DOORS Database
├── Project
├── Folder
├── Module
└── ...
```

它代表整个 DOORS 数据库环境。

---

## 3.2 Project

Project 主要用于**项目级组织和管理**。

例如：

```text
ADAS Project
├── Requirements
├── Design
├── Test
└── Interface
```

Project 更偏向于管理和组织，并不是需求内容的主要承载对象。

---

## 3.3 Folder

Folder 是目录结构，用于组织 Project、Module 等资源。

例如：

```text
ADAS Project
│
├── 01 Requirements
│   ├── Customer Requirements
│   └── System Requirements
│
├── 02 Design
│
└── 03 Test
    └── Test Cases
```

Folder 可以理解为普通文件系统中的目录。

---

# 4. Module：DOORS 的核心概念

Module 是 DOORS 最重要的概念之一。

可以把 Module 理解为：

> **一份结构化的需求文档或需求集合。**

例如：

```text
System Requirements
```

Module 中包含大量 Object，并且 Object 通常具有层级结构：

```text
System Requirements
│
├── 1. System
│   │
│   ├── 1.1 Vehicle
│   │   ├── 1.1.1 Speed
│   │   └── 1.1.2 Position
│   │
│   └── 1.2 Environment
│
└── 2. ADAS
    │
    ├── 2.1 Lane Detection
    └── 2.2 Lane Warning
```

因此 Module 并不是简单的：

```text
List<Object>
```

而更接近：

```text
Structured Document
        │
        └── Object Tree
```

---

# 5. Object：实际的数据内容

Object 可以理解为：

> **Module 中的一条内容/条目。**

例如：

```text
Object #1001

系统应当在车辆速度超过 60km/h 时
发出车道偏离警告。
```

一个 Object 可能包含：

```text
Object
├── ID
├── Object Number
├── Text
├── Attributes
├── Parent
├── Children
├── Incoming Links
└── Outgoing Links
```

因此：

```text
Module
 ├── Object
 ├── Object
 ├── Object
 └── Object
```

构成了 DOORS 最核心的数据内容。

---

# 6. Object 的业务类型

一个非常重要的概念是：

> **DOORS Object 本身是通用对象，并不天然等于 Requirement。**

Object 的业务语义通常来自：

```text
Module
+
Object Attributes
+
Object Hierarchy
+
客户自身的建模规则
```

例如：

```text
Module = System Requirements
Object Type = Functional Requirement
```

可以认为该 Object 是：

```text
Functional Requirement
```

又例如：

```text
Module = Use Cases
```

则其中的 Object 可能代表：

```text
Use Case
```

因此不能简单认为：

```text
DOORS Object = Requirement
```

更合理的理解是：

```text
                   DOORS Object
                        │
              ┌─────────┼─────────┐
              │         │         │
            Module   Attributes  Hierarchy
              │         │         │
              └─────────┼─────────┘
                        ↓
                   Business Type
```

---

# 7. Object Attribute

Object Attribute 用于描述 Object 的业务属性。

例如：

```text
Object
├── Requirement ID = SYS-001
├── Type = Functional Requirement
├── Priority = High
├── Status = Approved
├── Owner = Alice
└── Safety Level = ASIL-B
```

不同客户可以定义完全不同的 Attribute。

因此 DOORS 数据同步时，不应该只同步：

```text
Object ID
Object Text
```

而应该考虑：

```text
Object
├── ID
├── Text
└── Attributes
      ├── Name
      └── Value
```

---

# 8. Object Hierarchy

Module 中的 Object 通常具有父子层级。

例如：

```text
System
│
├── Vehicle
│   ├── Speed
│   └── Position
│
└── ADAS
    ├── Lane Detection
    └── Lane Warning
```

Hierarchy 表示：

> **Object 在文档中的结构关系。**

可以抽象为：

```text
Parent Object
      │
      ├── Child Object
      ├── Child Object
      └── Child Object
```

因此：

```text
Hierarchy = Tree
```

---

# 9. Hierarchy 与 Link 的区别

这是理解 DOORS 最重要的概念之一。

## 9.1 Hierarchy

Hierarchy 表示：

> **“这个 Object 属于谁？”**

例如：

```text
ADAS
└── Lane Keeping
    └── Lane Detection
```

这是文档结构。

---

## 9.2 Link

Link 表示：

> **“这个 Object 和另一个 Object 存在什么业务追踪关系？”**

例如：

```text
Customer Requirement
        │
        │ derives
        ↓
System Requirement
        │
        │ implemented by
        ↓
Software Requirement
        │
        │ verified by
        ↓
Test Case
```

所以可以简单记忆：

```text
Hierarchy = Tree
Link      = Graph
```

DOORS 同时具有：

```text
Document Tree
       +
Traceability Graph
```

---

# 10. Link：需求追踪关系

Link 是 DOORS 的核心能力之一。

Link 用于建立 Object 与 Object 之间的关系。

例如：

```text
Customer Requirement
        │
        │ satisfies
        ↓
System Requirement
```

或者：

```text
System Requirement
        │
        │ verified by
        ↓
Test Case
```

Link 通常具有：

```text
Source Object
      │
      │ Link
      ↓
Target Object
```

因此 Link 是有方向的。

从 Source Object 看：

```text
Outgoing Link
```

从 Target Object 看：

```text
Incoming Link
```

---

# 11. Link 的意义

Link 的核心价值是：

> **Requirements Traceability（需求追踪）。**

例如：

```text
Customer Requirement
        ↓
System Requirement
        ↓
Software Requirement
        ↓
Test Case
```

这样可以回答：

* 这个系统需求来自哪个客户需求？
* 这个需求由什么软件需求实现？
* 这个需求由哪个测试用例验证？
* 如果需求修改，会影响哪些测试？

因此，如果进行 DOORS 数据同步：

> **Link 通常属于必须重点保留的数据。**

如果只同步 Object：

```text
Object
Text
Attribute
```

得到的是一堆需求文档。

如果同步：

```text
Object
+
Hierarchy
+
Link
```

才能保留完整的需求追踪网络。

---

# 12. Link Module

DOORS 中还存在 Link Module / Linkset 等概念。

它们主要用于管理和定义 Module 之间的链接关系。

例如：

```text
System Requirements
        │
        │ satisfies
        ↓
Customer Requirements
```

可以存在相应的 Link Module / Linkset 定义。

因此需要区分：

```text
Link Module
    ↓
管理/定义 Link 类型和链接集合

Link
    ↓
具体 Object → Object 的关系
```

不要把 Link Module 和具体 Link 当成同一个概念。

---

# 13. View：如何查看 Module

View 可以理解为：

> **Module 的展示和筛选配置。**

例如 Module 中有：

```text
10,000 Objects
```

可以创建不同 View：

```text
View A
只显示 Approved Requirements

View B
只显示 High Priority Requirements

View C
显示 Requirement + Status + Owner
```

View 并不会创建另一份 Object 数据。

本质上：

```text
同一个 Module
       │
       ├── View A
       ├── View B
       └── View C
```

它们还是查看同一批 Object。

因此：

```text
View ≠ Object
View ≠ Object Version
View ≈ Presentation / Query Configuration
```

---

# 14. Baseline：历史版本快照

Baseline 可以理解为：

> **Module 在某个时间点的只读冻结版本。**

例如：

```text
Current Module
     │
     ├── Baseline V1.0
     ├── Baseline V1.1
     └── Baseline V2.0
```

当前 Module 可能已经发生变化：

```text
Current:
REQ-001 = L2+ 自动驾驶
```

但是：

```text
Baseline V1.0:
REQ-001 = L2 自动驾驶
```

仍然保持历史状态。

因此 Baseline 的核心作用是：

> **保存某个时间点的需求状态，用于版本追溯和历史比较。**

---

# 15. Baseline 与 View 的区别

可以用一句话记忆：

```text
View
= 怎么看

Baseline
= 当时是什么
```

也就是：

```text
View
    → 展示维度

Baseline
    → 时间维度
```

---

# 16. Baseline Set

当一个项目存在多个相互关联的 Module：

```text
Customer Requirements
System Requirements
Software Requirements
Test Cases
```

它们之间存在 Link：

```text
Customer Requirement
        ↓
System Requirement
        ↓
Software Requirement
        ↓
Test Case
```

项目发布 V1.0 时，可能需要将这些 Module 的 Baseline 作为一个整体进行管理：

```text
Baseline Set V1.0
│
├── Customer Requirement Baseline
├── System Requirement Baseline
├── Software Requirement Baseline
└── Test Case Baseline
```

因此：

```text
Baseline
    = 一个 Module 的冻结版本

Baseline Set
    = 多个相关 Module 的整体版本快照
```

---

# 17. DOORS 的四个核心维度

将所有概念进一步抽象，可以得到：

## 17.1 Structure：结构

解决：

> 数据在哪里？文档如何组织？

```text
Project
   ↓
Folder
   ↓
Module
   ↓
Object Hierarchy
```

---

## 17.2 Content：内容

解决：

> 需求本身是什么？

```text
Object
   ├── Text
   └── Attributes
```

---

## 17.3 Traceability：追踪

解决：

> 需求之间有什么关系？

```text
Object
   │
   └── Link
         ↓
       Object
```

---

## 17.4 Configuration：配置与版本

解决：

> 某个时间点到底是什么状态？

```text
Module
 ├── View
 └── Baseline
       ↓
   Baseline Set
```

---

# 18. DOORS 数据模型总结

可以将 DOORS 抽象成下面的模型：

```text
                         DOORS
                           │
                    Database / Project
                           │
                         Folder
                           │
                         Module
                           │
              ┌────────────┼────────────┐
              │            │            │
          Object Tree     View       Baseline
              │                         │
              │                    Baseline Set
              │
        ┌─────┴─────┐
        │           │
     Object      Object
        │           │
        └─── Link ──┘
```

---

# 19. 核心概念速查表

| 概念           | 核心含义                | 主要作用      |
| ------------ | ------------------- | --------- |
| Database     | DOORS 数据库           | 整体数据空间    |
| Project      | 项目组织                | 项目级管理     |
| Folder       | 目录                  | 资源组织      |
| Module       | 结构化需求文档/集合          | 核心数据容器    |
| Object       | Module 中的一条内容       | 承载实际需求数据  |
| Attribute    | Object 的属性          | 描述业务信息    |
| Hierarchy    | Object 父子关系         | 文档结构      |
| Link         | Object 与 Object 的关系 | 需求追踪      |
| Link Module  | Link 管理/定义          | 管理链接类型和集合 |
| View         | Module 展示配置         | 筛选、排序、展示  |
| Baseline     | Module 历史快照         | 版本追溯      |
| Baseline Set | 多 Module 的整体快照      | 配置/发布管理   |

---

# 20. DOORS → 新 PLM 的数据同步思路

对于将 DOORS 数据同步到新 PLM 的场景，建议不要直接把 DOORS Object 转换成某一种业务对象。

推荐分成两层：

```text
                    DOORS
                      │
                      ↓
              ┌──────────────┐
              │ DOORS Raw    │
              │ Data Model   │
              └──────────────┘
                      │
          ┌───────────┼───────────┐
          ↓           ↓           ↓
       Module       Object       Link
          │           │
          │       Attributes
          │           │
          └───────────┼───────────┘
                      ↓
              Mapping / Transform
                      │
                      ↓
              PLM Domain Model
```

建议 Raw Model 至少保留：

```text
DoorsProject
DoorsFolder
DoorsModule
DoorsObject
DoorsObjectAttribute
DoorsObjectHierarchy
DoorsLink
DoorsView
DoorsBaseline
DoorsBaselineSet
```

这样可以避免过早丢失 DOORS 原始信息。

---

# 21. 推荐的数据映射关系

可以初步考虑：

| DOORS            | 新 PLM                                    |
| ---------------- | ---------------------------------------- |
| Project          | Workspace / Project                      |
| Folder           | Folder                                   |
| Module           | Document / Requirement Set               |
| Object           | Requirement / Use Case / Test Case 等业务对象 |
| Object Attribute | Property / Attribute                     |
| Object Hierarchy | Parent-Child                             |
| Link             | Trace Relation                           |
| View             | View / Query Configuration               |
| Baseline         | Version / Baseline                       |
| Baseline Set     | Release / Configuration                  |

这里尤其要注意：

```text
DOORS Object
      ≠
PLM Requirement
```

应该通过：

```text
Module
+
Object Attributes
+
Hierarchy
+
客户配置规则
```

判断 Object 在新 PLM 中对应什么业务类型。

---

# 22. 面向 DOORS 同步项目的最终抽象

如果只保留最重要的模型，可以将 DOORS 蒸馏成：

```text
                         DOORS
                           │
                           ↓
                        Module
                           │
                    ┌──────┴──────┐
                    ↓             ↓
                 Object         Hierarchy
                    │
             ┌──────┴──────┐
             ↓             ↓
         Attribute       Link
                           │
                           ↓
                         Object

Module
 ├── View
 └── Baseline
       └── Baseline Set
```

最终只需要记住：

> **Module 是文档/需求集合，Object 是内容，Attribute 是内容属性，Hierarchy 是文档结构，Link 是需求追踪关系，View 是查看方式，Baseline 是历史快照，Baseline Set 是多个 Module 的整体版本。**

这套模型基本覆盖了从**系统理解、API/DXL 数据获取，到 DOORS → 新 PLM 数据同步设计**所需要的核心概念。
