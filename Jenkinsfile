// forge-admin CI 流水线(通用形态,接入任意 Jenkins 即用;Gitee Go 可参考各 stage 命令)
pipeline {
    agent any
    stages {
        stage('Backend') {
            steps {
                sh 'command -v pnpm >/dev/null 2>&1 || corepack enable'
                sh 'pnpm run check:backend'
            }
        }
        stage('AI MySQL migrations') {
            steps {
                sh 'bash scripts/check-ai-mysql.sh'
            }
        }
        stage('Frontend') {
            steps {
                sh '''
                    pnpm install --frozen-lockfile --prefer-offline
                    CI=true pnpm run check:frontend
                    pnpm run build:frontend
                '''
            }
        }
        stage('Miniapp H5') {
            steps {
                sh 'pnpm run build:miniapp:h5'
            }
        }
    }
    post {
        failure {
            echo 'CI 失败，请检查后端测试、管理端或小程序 H5 构建日志'
        }
    }
}
