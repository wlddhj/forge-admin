// forge-admin CI 流水线(通用形态,接入任意 Jenkins 即用;Gitee Go 可参考各 stage 命令)
pipeline {
    agent any
    stages {
        stage('Backend') {
            steps {
                sh 'cd apps/forge-server && mvn -B -Dmaven.test.skip=false test'
            }
        }
        stage('Frontend') {
            steps {
                sh '''
                    cd apps/forge-web
                    corepack enable || true
                    pnpm install --prefer-offline
                    CI=true npx vitest run --reporter=basic
                    npx vue-tsc --noEmit
                    pnpm lint
                    node ../../scripts/frontend-spec-guard.mjs
                    pnpm build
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
