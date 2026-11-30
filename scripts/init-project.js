#!/usr/bin/env node

/**
 * 项目初始化脚本
 * 用于基于 forge-admin 模板创建新项目
 * 复制模板到新目录后在新目录中修改，不影响模板本身
 * 端口会与模板错开：后台 8180 -> 8081，前端 3000 -> 3001
 *
 * 使用方法: pnpm run init <项目名称> "<项目描述>" <包名>
 * 示例: pnpm run init my-admin "我的管理系统" com.mycompany
 */

const fs = require('fs')
const path = require('path')

// 颜色输出
const colors = {
  reset: '\x1b[0m',
  green: '\x1b[32m',
  yellow: '\x1b[33m',
  red: '\x1b[31m',
  cyan: '\x1b[36m'
}

function log(message, color = 'reset') {
  console.log(`${colors[color]}${message}${colors.reset}`)
}

// 解析命令行参数
function parseArgs() {
  const args = process.argv.slice(2)

  if (args.length < 3) {
    log('使用方法: pnpm run init <项目名称> "<项目描述>" <包名>', 'yellow')
    log('示例: pnpm run init my-admin "我的管理系统" com.mycompany', 'cyan')
    process.exit(1)
  }

  const projectName = args[0]
  const description = args[1]
  const basePackage = args[2]

  const nameKebab = projectName
    .replace(/([a-z])([A-Z])/g, '$1-$2')
    .toLowerCase()
    .replace(/[^a-z0-9-]/g, '-')

  const nameSnake = nameKebab.replace(/-/g, '_')

  return {
    projectName,
    description,
    basePackage,
    nameKebab,
    nameSnake
  }
}

// 验证包名
function validatePackageName(packageName) {
  const regex = /^[a-z][a-z0-9]*(\.[a-z][a-z0-9]*)+$/
  if (!regex.test(packageName)) {
    log('错误: 包名格式不正确，应为: com.example 或 com.company.project', 'red')
    process.exit(1)
  }
}

// 递归获取目录下所有文件
function getAllFiles(dirPath, arrayOfFiles = []) {
  const files = fs.readdirSync(dirPath)

  files.forEach(file => {
    const fullPath = path.join(dirPath, file)

    // 跳过特定目录（docs 目录需要处理，不跳过）
    if ([
      'node_modules', 'target', 'dist', '.git', '.idea',
      'logs', 'uploads', '.claude'
    ].includes(file)) {
      return
    }

    if (fs.statSync(fullPath).isDirectory()) {
      getAllFiles(fullPath, arrayOfFiles)
    } else {
      arrayOfFiles.push(fullPath)
    }
  })

  return arrayOfFiles
}

// 每个原始标识只替换一次，避免再次改写含 forge 的项目名或 Java 包名。
function makeTextReplacer(replacements) {
  const values = new Map(replacements.map(({ from, to }) => [from, to]))
  const alternatives = [...values.keys()]
    .sort((a, b) => b.length - a.length)
    .map(from => from === 'forge'
      ? '\\bforge\\b'
      : from.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'))
  const pattern = new RegExp(alternatives.join('|'), 'g')
  return text => text.replace(pattern, match => values.get(match))
}

function replaceInFile(filePath, replaceText) {
  const content = fs.readFileSync(filePath, 'utf8')
  const updated = replaceText(content)
  if (updated === content) return false
  fs.writeFileSync(filePath, updated)
  return true
}

// 重命名 Java 包目录
function renamePackageDir(oldPackage, newPackage, srcDir) {
  const oldPath = path.join(srcDir, oldPackage.replace(/\./g, '/'))
  const newPath = path.join(srcDir, newPackage.replace(/\./g, '/'))

  if (!fs.existsSync(oldPath)) {
    return false
  }
  if (oldPath === newPath) return true

  if (newPath.startsWith(oldPath + path.sep)) {
    // 目标是原包的子目录时，先移出原包，避免复制到自身。
    const tempDir = fs.mkdtempSync(path.join(srcDir, '.init-package-'))
    const movedPath = path.join(tempDir, 'package')
    fs.renameSync(oldPath, movedPath)
    fs.mkdirSync(path.dirname(newPath), { recursive: true })
    fs.renameSync(movedPath, newPath)
    fs.rmdirSync(tempDir)
  } else {
    fs.mkdirSync(path.dirname(newPath), { recursive: true })
    fs.cpSync(oldPath, newPath, { recursive: true })
    fs.rmSync(oldPath, { recursive: true })
  }
  // 只清理旧包的空父目录，保留同一模块的其他空目录。
  let oldParent = path.dirname(oldPath)
  while (oldParent !== srcDir && fs.readdirSync(oldParent).length === 0) {
    fs.rmdirSync(oldParent)
    oldParent = path.dirname(oldParent)
  }
  log(`  ✓ 重命名包目录: ${oldPackage} -> ${newPackage} (${path.relative(process.cwd(), srcDir)})`, 'green')
  return true
}

// 查找所有 src/main/java 与 src/test/java 目录
function findJavaSourceRoots(baseDir) {
  const results = []
  const skipDirs = ['node_modules', 'target', 'dist', '.git', '.idea', 'logs', 'uploads', '.claude']

  function walk(dir) {
    const name = path.basename(dir)
    if (skipDirs.includes(name)) return

    if (dir.endsWith(path.join('src', 'main', 'java')) || dir.endsWith(path.join('src', 'test', 'java'))) {
      results.push(dir)
      return
    }

    try {
      const entries = fs.readdirSync(dir, { withFileTypes: true })
      for (const entry of entries) {
        if (entry.isDirectory()) {
          walk(path.join(dir, entry.name))
        }
      }
    } catch (e) {
      // ignore
    }
  }

  walk(baseDir)
  return results
}

// 主函数
function main() {
  log('\n========================================', 'cyan')
  log('  forge-admin 项目初始化脚本', 'cyan')
  log('========================================\n', 'cyan')

  const config = parseArgs()
  validatePackageName(config.basePackage)

  log('配置信息:', 'yellow')
  log(`  项目名称: ${config.projectName}`)
  log(`  项目描述: ${config.description}`)
  log(`  包名: ${config.basePackage}`)
  log(`  标识符 (kebab): ${config.nameKebab}`)
  log(`  标识符 (snake): ${config.nameSnake}\n`)

  const rootDir = path.resolve(__dirname, '..')
  const targetDir = path.resolve(rootDir, '..', config.nameKebab)

  if (fs.existsSync(targetDir)) {
    log(`错误: 目标目录已存在: ${targetDir}`, 'red')
    process.exit(1)
  }

  // 目标目录（及其缺失的父级目录）不存在时自动创建
  fs.mkdirSync(targetDir, { recursive: true })
  log(`✓ 已创建目标目录: ${targetDir}`, 'green')

  const namePascal = config.nameKebab
    .split('-')
    .map(part => part.charAt(0).toUpperCase() + part.slice(1))
    .join('')

  // 定义待替换的模板标识
  const replacements = [
    // 端口替换（新项目端口与模板错开，避免本机同时启动时冲突）
    // 后台 8180 -> 8081；只能按上下文形态枚举替换：
    // 裸替换 8180/3000 会误伤大屏 geojson 坐标数字与超时毫秒数/版本号等
    { from: 'localhost:8180', to: 'localhost:8081' },
    { from: 'backend:8180', to: 'backend:8081' },
    { from: 'forge-server:8180', to: `${config.nameKebab}-server:8081` },
    { from: 'SERVER_PORT:8180', to: 'SERVER_PORT:8081' },
    { from: 'port: 8180', to: 'port: 8081' },
    { from: '8180:8180', to: '8081:8081' },
    { from: 'PORT=8180', to: 'PORT=8081' },
    { from: 'EXPOSE 8180', to: 'EXPOSE 8081' },
    { from: '| 8180 |', to: '| 8081 |' },
    // 前端 3000 -> 3001
    { from: 'localhost:3000', to: 'localhost:3001' },
    { from: 'port: 3000', to: 'port: 3001' },
    { from: '（端口 3000）', to: '（端口 3001）' },
    // 后端替换
    { from: 'ForgeAdminApplication', to: `${namePascal}Application` },
    { from: 'com.forge.admin', to: config.basePackage },
    { from: 'com.forge', to: config.basePackage },
    { from: 'forge_admin-page-config', to: `${config.nameSnake}-page-config` },
    { from: 'forge-module-contract-biz', to: `${config.nameKebab}-module-contract-biz` },
    { from: 'forge-module-contract-api', to: `${config.nameKebab}-module-contract-api` },
    { from: 'forge-module-contract', to: `${config.nameKebab}-module-contract` },
    // Maven 子模块（长名优先）- 包含占位符的模板字符串
    { from: 'forge-module-{module}-biz', to: `${config.nameKebab}-module-{module}-biz` },
    { from: 'forge-module-{module}-api', to: `${config.nameKebab}-module-{module}-api` },
    { from: 'forge-module-{module}', to: `${config.nameKebab}-module-{module}` },
    // Maven 子模块 - 具体模块名
    { from: 'forge-module-workflow-biz', to: `${config.nameKebab}-module-workflow-biz` },
    { from: 'forge-module-workflow-api', to: `${config.nameKebab}-module-workflow-api` },
    { from: 'forge-module-workflow', to: `${config.nameKebab}-module-workflow` },
    { from: 'forge-module-system-biz', to: `${config.nameKebab}-module-system-biz` },
    { from: 'forge-module-system-api', to: `${config.nameKebab}-module-system-api` },
    { from: 'forge-module-system', to: `${config.nameKebab}-module-system` },
    { from: 'forge-module-screen-biz', to: `${config.nameKebab}-module-screen-biz` },
    { from: 'forge-module-screen-api', to: `${config.nameKebab}-module-screen-api` },
    { from: 'forge-module-screen', to: `${config.nameKebab}-module-screen` },
    { from: 'forge-module-ai-biz', to: `${config.nameKebab}-module-ai-biz` },
    { from: 'forge-module-ai-api', to: `${config.nameKebab}-module-ai-api` },
    { from: 'forge-module-ai', to: `${config.nameKebab}-module-ai` },
    { from: 'forge-module-plugin', to: `${config.nameKebab}-module-plugin` },
    { from: 'forge-module-demo', to: `${config.nameKebab}-module-demo` },
    { from: 'forge-spring-boot-starter-localcache', to: `${config.nameKebab}-spring-boot-starter-localcache` },
    { from: 'forge-spring-boot-starter-mybatis', to: `${config.nameKebab}-spring-boot-starter-mybatis` },
    { from: 'forge-spring-boot-starter-plugin', to: `${config.nameKebab}-spring-boot-starter-plugin` },
    { from: 'forge-spring-boot-starter-redis', to: `${config.nameKebab}-spring-boot-starter-redis` },
    { from: 'forge-spring-boot-starter-security', to: `${config.nameKebab}-spring-boot-starter-security` },
    { from: 'forge-spring-boot-starter-tenant', to: `${config.nameKebab}-spring-boot-starter-tenant` },
    { from: 'forge-spring-boot-starter-web', to: `${config.nameKebab}-spring-boot-starter-web` },
    { from: 'forge-dependencies', to: `${config.nameKebab}-dependencies` },
    { from: 'forge-framework', to: `${config.nameKebab}-framework` },
    { from: 'forge-common', to: `${config.nameKebab}-common` },
    { from: 'forge-admin', to: config.nameKebab },
    { from: 'forge_admin', to: config.nameSnake },
    { from: '聚能后台管理系统', to: config.description },
    { from: 'forge-server', to: `${config.nameKebab}-server` },
    { from: 'forge-web', to: `${config.nameKebab}-web` },
    { from: 'forge-miniapp', to: `${config.nameKebab}-miniapp` },
    { from: 'forge-screen', to: `${config.nameKebab}-screen` },
    // AI 服务描述（在通用 forge 规则之前，避免 "Forge Admin" 被拆解替换）
    { from: 'AI service for Forge Admin', to: `AI service for ${config.projectName}` },
    // 根 artifactId（必须在所有 forge-* 之后）
    { from: 'forge', to: config.nameKebab },
  ]

  // 需要处理的文件扩展名
  const targetExtensions = [
    '.java', '.xml', '.yml', '.yaml', '.properties',
    '.vue', '.ts', '.js', '.json', '.html', '.env', '.sql', '.md',
    '.py', '.toml',
    '.imports'
  ]
  // 需要替换模板路径的额外文件
  const targetFilenames = ['Dockerfile', 'server.sh', 'remove-module.sh', 'nginx.conf', 'frontend-spec-guard.mjs']

  // 复制时排除本地构建和流程产物以及初始化脚本自身
  const EXCLUDE_DIRS = ['node_modules', 'target', 'dist', '.git', '.idea', 'logs', 'uploads', '.claude', '.flow-neo', '.playwright-mcp', '.worktrees', '.template']
  const EXCLUDE_FILES = ['init-project.js', '.DS_Store']
  const generatedHooksDir = path.join(rootDir, '.husky', '_')

  log(`1. 复制模板到新目录: ${targetDir}`, 'yellow')
  fs.cpSync(rootDir, targetDir, {
    recursive: true,
    filter: (src) => {
      const name = path.basename(src)
      return src === rootDir ||
        (src !== generatedHooksDir && !EXCLUDE_DIRS.includes(name) && !EXCLUDE_FILES.includes(name))
    }
  })
  log('  ✓ 复制完成（已排除本地构建和流程产物、初始化脚本）', 'green')

  // 清理新项目 package.json 中的 init 命令（脚手架一次性脚本，不带入新项目）
  const pkgFile = path.join(targetDir, 'package.json')
  if (fs.existsSync(pkgFile)) {
    let pkg = fs.readFileSync(pkgFile, 'utf8')
    pkg = pkg.replace(/^\s*"init": "node scripts\/init-project\.js",\r?\n/m, '')
    fs.writeFileSync(pkgFile, pkg)
  }

  log('\n2. 替换文件内容...', 'yellow')
  const files = getAllFiles(targetDir)
  let replacedCount = 0

  // 大屏编辑器（apps/forge-screen）是解耦的 iframe SPA，其内部 forge 标识
  // （src/api/forge 目录、forgeDataSourceId/forgeParams 属性名、FORGE 枚举、
  // chart-data-forge 类名等）是与主项目约定的集成协议及存量配置 JSON 的键名，
  // 不随项目名替换，否则新项目读写存量大屏配置时键名对不上导致页面错误；
  // 该目录仅应用精确规则（forge-admin 等注释文案），剔除兜底的短词 forge 替换。
  const screenDirPrefix = path.join(targetDir, 'apps', 'forge-screen') + path.sep
  const replaceText = makeTextReplacer(replacements)
  const replaceScreenText = makeTextReplacer(replacements.filter(rule => rule.from !== 'forge'))

  files.forEach(file => {
    const ext = path.extname(file)
    const basename = path.basename(file)
    if (basename === 'pnpm-lock.yaml') return
    if (targetExtensions.includes(ext) || targetFilenames.includes(basename) || file.includes('.env')) {
      if (replaceInFile(file, file.startsWith(screenDirPrefix) ? replaceScreenText : replaceText)) {
        replacedCount++
        log(`  ✓ ${path.relative(targetDir, file)}`, 'green')
      }
    }
  })

  log(`\n  共替换 ${replacedCount} 个文件\n`)

  // 重命名 Java 包目录（自动扫描所有模块）
  log('3. 重命名 Java 包目录...', 'yellow')
  const serverDir = path.join(targetDir, 'apps/forge-server')
  const javaSourceRoots = findJavaSourceRoots(serverDir)

  log(`  发现 ${javaSourceRoots.length} 个 Java 源码根目录`, 'cyan')

  // 先尝试 com.forge（当前包名），找不到时兼容旧模板。
  javaSourceRoots.forEach(javaDir => {
    if (!renamePackageDir('com.forge', config.basePackage, javaDir)) {
      renamePackageDir('com.forge.admin', config.basePackage, javaDir)
    }
  })

  // 重命名启动类文件
  log('\n4. 重命名启动类...', 'yellow')
  const newPackagePath = config.basePackage.replace(/\./g, '/')
  javaSourceRoots.forEach(javaDir => {
    const oldAppFile = path.join(javaDir, newPackagePath, 'ForgeAdminApplication.java')
    if (fs.existsSync(oldAppFile)) {
      const newAppFile = path.join(javaDir, newPackagePath, `${namePascal}Application.java`)
      fs.renameSync(oldAppFile, newAppFile)
      log(`  ✓ ForgeAdminApplication.java -> ${namePascal}Application.java`, 'green')
    }
  })

  // 重命名应用目录
  log('\n5. 重命名应用目录...', 'yellow')
  const dirRenames = [
    { from: 'forge-server', to: `${config.nameKebab}-server` },
    { from: 'forge-web', to: `${config.nameKebab}-web` },
    { from: 'forge-miniapp', to: `${config.nameKebab}-miniapp` },
    { from: 'forge-screen', to: `${config.nameKebab}-screen` },
  ]
  dirRenames.forEach(({ from, to }) => {
    const oldDir = path.join(targetDir, 'apps', from)
    const newDir = path.join(targetDir, 'apps', to)
    if (fs.existsSync(oldDir) && from !== to) {
      fs.renameSync(oldDir, newDir)
      log(`  ✓ apps/${from} -> apps/${to}`, 'green')
    }
  })

  // 重命名后端子模块目录（由深到浅）
  log('\n5.5. 重命名后端子模块目录...', 'yellow')
  const renamedServerDir = path.join(targetDir, 'apps', `${config.nameKebab}-server`)
  if (fs.existsSync(renamedServerDir)) {
    const submoduleRenames = [
      // 合同模板管理
      { from: 'forge-module-contract/forge-module-contract-api', to: `forge-module-contract/${config.nameKebab}-module-contract-api` },
      { from: 'forge-module-contract/forge-module-contract-biz', to: `forge-module-contract/${config.nameKebab}-module-contract-biz` },
      // 中层目录
      // forge-framework 子目录（深层优先）
      { from: 'forge-framework/forge-common', to: `forge-framework/${config.nameKebab}-common` },
      { from: 'forge-framework/forge-spring-boot-starter-localcache', to: `forge-framework/${config.nameKebab}-spring-boot-starter-localcache` },
      { from: 'forge-framework/forge-spring-boot-starter-mybatis', to: `forge-framework/${config.nameKebab}-spring-boot-starter-mybatis` },
      { from: 'forge-framework/forge-spring-boot-starter-plugin', to: `forge-framework/${config.nameKebab}-spring-boot-starter-plugin` },
      { from: 'forge-framework/forge-spring-boot-starter-redis', to: `forge-framework/${config.nameKebab}-spring-boot-starter-redis` },
      { from: 'forge-framework/forge-spring-boot-starter-security', to: `forge-framework/${config.nameKebab}-spring-boot-starter-security` },
      { from: 'forge-framework/forge-spring-boot-starter-tenant', to: `forge-framework/${config.nameKebab}-spring-boot-starter-tenant` },
      { from: 'forge-framework/forge-spring-boot-starter-web', to: `forge-framework/${config.nameKebab}-spring-boot-starter-web` },
      // forge-module-system 子目录
      { from: 'forge-module-system/forge-module-system-api', to: `forge-module-system/${config.nameKebab}-module-system-api` },
      { from: 'forge-module-system/forge-module-system-biz', to: `forge-module-system/${config.nameKebab}-module-system-biz` },
      // forge-module-workflow 子目录
      { from: 'forge-module-workflow/forge-module-workflow-api', to: `forge-module-workflow/${config.nameKebab}-module-workflow-api` },
      { from: 'forge-module-workflow/forge-module-workflow-biz', to: `forge-module-workflow/${config.nameKebab}-module-workflow-biz` },
      // forge-module-ai 子目录
      { from: 'forge-module-ai/forge-module-ai-api', to: `forge-module-ai/${config.nameKebab}-module-ai-api` },
      { from: 'forge-module-ai/forge-module-ai-biz', to: `forge-module-ai/${config.nameKebab}-module-ai-biz` },
      // forge-module-screen 子目录
      { from: 'forge-module-screen/forge-module-screen-api', to: `forge-module-screen/${config.nameKebab}-module-screen-api` },
      { from: 'forge-module-screen/forge-module-screen-biz', to: `forge-module-screen/${config.nameKebab}-module-screen-biz` },
      // 中层目录
      { from: 'forge-framework', to: `${config.nameKebab}-framework` },
      { from: 'forge-module-system', to: `${config.nameKebab}-module-system` },
      { from: 'forge-module-workflow', to: `${config.nameKebab}-module-workflow` },
      { from: 'forge-module-ai', to: `${config.nameKebab}-module-ai` },
      { from: 'forge-module-screen', to: `${config.nameKebab}-module-screen` },
      { from: 'forge-module-contract', to: `${config.nameKebab}-module-contract` },
      { from: 'forge-module-plugin', to: `${config.nameKebab}-module-plugin` },
      { from: 'forge-module-demo', to: `${config.nameKebab}-module-demo` },
      { from: 'forge-dependencies', to: `${config.nameKebab}-dependencies` },
      // 内部 forge-server 模块（启动入口）
      { from: 'forge-server', to: `${config.nameKebab}-server` },
    ]
    submoduleRenames.forEach(({ from, to }) => {
      const oldDir = path.join(renamedServerDir, from)
      const newDir = path.join(renamedServerDir, to)
      if (fs.existsSync(oldDir) && from !== to) {
        fs.renameSync(oldDir, newDir)
        log(`  ✓ ${from} -> ${to}`, 'green')
      }
    })
  }

  // 仅重命名锁文件中的 workspace importer 键，保留已锁定的依赖版本。
  const lockFile = path.join(targetDir, 'pnpm-lock.yaml')
  if (fs.existsSync(lockFile) && replaceInFile(lockFile, text =>
    text.replace(/^  apps\/forge-(web|miniapp):$/gm, (_, app) => `  apps/${config.nameKebab}-${app}:`)
  )) {
    log('  ✓ 更新 pnpm-lock.yaml 的工作区路径', 'green')
  }

  log('\n========================================', 'cyan')
  log('  初始化完成！', 'green')
  log('========================================\n', 'cyan')

  log(`新项目路径: ${targetDir}`, 'green')
  log('（模板目录未做任何修改）\n')
  log(`端口（与模板错开）: 后台 8081，前端 3001\n`, 'cyan')

  log('后续步骤:', 'yellow')
  log(`  1. 进入新项目: cd ${targetDir}`)
  log('  2. 初始化仓库并安装依赖: git init && pnpm install --frozen-lockfile')
  log(`  3. 创建数据库: mysql -u root -p -e "CREATE DATABASE IF NOT EXISTS ${config.nameSnake} DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"`)
  log(`     并导入: mysql -u root -p ${config.nameSnake} < sql/init.sql`)
  log('  4. 更新 .env 文件中的配置')
  log(`  5. 启动后端: cd apps/${config.nameKebab}-server && mvn spring-boot:run`)
  log('  6. 启动前端: pnpm run dev:frontend')
  log(`  7. 启动大屏编辑器: cd apps/${config.nameKebab}-screen && pnpm install && pnpm dev`)
  log('')
}

main()
