import { test, expect } from '@playwright/test'

test('patient can manage chats and reach booking without a model', async ({page}, info) => {
  const now = new Date().toISOString()
  const chat = {id:'c1',title:'新对话',createdAt:now,updatedAt:now}
  let exists = false
  const messages: object[] = []
  await page.route(url => url.pathname.startsWith('/api/'), async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname.slice(4)
    const json = (data: unknown) => route.fulfill({json:data})
    if (path === '/me') return json({id:'test',username:'patient@example.invalid',roles:['PATIENT']})
    if (path === '/auth/csrf') return json({token:'test'})
    if (path === '/departments') return json([{id:1,name:'内科',active:true}])
    if (path === '/schedules/calendar') return json({today:'2026-12-19',timeZone:'Asia/Shanghai'})
    if (path === '/chat/sessions') {
      if (request.method()==='GET') return json(exists?[chat]:[])
      exists = true
      chat.title = request.postDataJSON().title
      return json(chat)
    }
    if (path === '/chat/sessions/c1/messages') {
      messages.push({role:'USER',id:'1',content:'你好',createdAt:now},
        {role:'ASSISTANT',id:'2',content:'你好，请问想了解什么？',createdAt:now})
      return json({answer:'你好，请问想了解什么？',exchange:messages,conversationId:'c1',traceId:'test',sources:[]})
    }
    if (path.endsWith('/restore')) { exists=true;return route.fulfill({status:204}) }
    if (path === '/chat/sessions/c1') {
      if (request.method()==='PATCH') {
        chat.title = request.postDataJSON().title
        return json(chat)
      }
      if (request.method()==='DELETE') { exists=false;return route.fulfill({status:204}) }
      return json({conversation:chat,messages})
    }
    return json([])
  })
  page.on('pageerror',err=>console.error(err.message))
  await page.goto('/')
  const editor = page.getByRole('textbox',{name:'消息内容'})
  await expect(editor).toBeEnabled({timeout:30000})
  await page.screenshot({path:info.outputPath('welcome.png')})
  await editor.fill('你好')
  await editor.press('Enter')
  await expect(page.getByText('你好，请问想了解什么？')).toBeVisible()
  const manage = page.getByRole('button',{name:/管理对话/})
  await manage.click()
  await page.getByText('重命名',{exact:true}).click()
  await page.getByRole('dialog').getByRole('textbox').fill('门诊咨询')
  await page.getByRole('button',{name:'保存'}).click()
  await expect(page.getByRole('heading',{name:'门诊咨询'})).toBeVisible()
  await manage.click()
  await page.getByText('删除对话',{exact:true}).click()
  await page.getByRole('button',{name:'删除对话'}).click()
  await page.getByText('撤销删除').click()
  await expect(page.getByText('你好，请问想了解什么？')).toBeVisible()
  await page.getByRole('menuitem',{name:'预约挂号'}).click()
  await page.getByLabel('预约科室').selectOption('1')
  await page.getByRole('button',{name:'查询号源'}).click()
  await expect(page.getByText(/当天暂无可预约/)).toBeVisible()
  await page.screenshot({path:info.outputPath('booking.png')})
  await page.getByRole('menuitem',{name:'我的预约'}).click()
  await expect(page.getByRole('heading',{name:'我的预约'})).toBeVisible()
  await page.getByRole('menuitem',{name:'智能咨询'}).click()
  await expect(editor).toBeEnabled()
  for (const width of [1280,1024,820]) {
    await page.setViewportSize({width,height:650})
    await expect(editor).toBeInViewport()
    expect(await page.locator('body').evaluate(el=>el.scrollWidth<=window.innerWidth)).toBe(true)
  }
})

test('independent booking requires confirmation and cancellation survives a failed refresh', async ({page}, info) => {
  const schedule = { id:2, doctorId:3, doctorName:'王医生', doctorTitle:'主任医师', departmentName:'内科',
    workDate:'2099-03-04', startTime:'09:00:00', endTime:'09:30:00', capacity:10, bookedCount:3, status:'OPEN' }
  const appointment = { id:4, schedule, scheduleId:2, appointmentNo:'HB20990304001',
    startsAt:'2099-03-04T01:00:00Z', createdAt:new Date().toISOString(), status:'CONFIRMED' }
  let saves = 0
  let cancelled = false
  await page.route(url => url.pathname.startsWith('/api/'), route => {
    const req = route.request()
    const path = new URL(req.url()).pathname.slice(4)
    const json = (data: unknown) => route.fulfill({json:data})
    if (path === '/me') return json({id:'test',username:'patient@example.invalid',roles:['PATIENT']})
    if (path === '/auth/csrf') return json({token:'test'})
    if (path === '/departments') return json([{id:1,name:'内科',active:true}])
    if (path === '/doctors') return json([{id:3,departmentId:1,name:'王医生',title:'主任医师'}])
    if (path === '/schedules/calendar') return json({today:schedule.workDate,timeZone:'Asia/Shanghai'})
    if (path === '/schedules/by-department') return json([schedule])
    if (path === '/appointments/preview') return json({schedule,previewToken:'test',
      expiresAt:new Date(Date.now()+300000).toISOString()})
    if (path === '/me/appointments/4/cancel') {
      cancelled = true
      return json({...appointment,status:'CANCELLED'})
    }
    if (path === '/me/appointments') {
      if (req.method()==='POST') {
        saves++
        expect(req.postDataJSON()).toEqual({previewToken:'test'})
        expect(req.headers()['idempotency-key']).toBeTruthy()
        return json(appointment)
      }
      return cancelled ? route.fulfill({status:503}) : json([appointment])
    }
    return route.fulfill({status:503})
  })
  await page.goto('/booking')
  await page.getByLabel('预约科室').selectOption('1')
  await expect(page.getByLabel('就诊日期')).toHaveValue(schedule.workDate)
  await page.getByRole('button',{name:'查询号源'}).click()
  await page.getByRole('button',{name:/选择 09/}).click()
  await expect(page.locator('.appointment-draft')).toContainText('王医生')
  expect(saves).toBe(0)
  await page.screenshot({path:info.outputPath('preview.png')})
  await page.getByRole('button',{name:'确认并提交预约'}).click()
  await expect(page.locator('.appointment-result')).toContainText(appointment.appointmentNo)
  expect(saves).toBe(1)
  await page.getByRole('menuitem',{name:'我的预约'}).click()
  await page.getByRole('button',{name:'取消预约',exact:true}).click()
  await page.getByRole('button',{name:'确认取消预约',exact:true}).click()
  await expect(page.getByText(/预约已取消，列表暂未同步/)).toBeVisible()
  await expect(page.locator('.appointment-card')).toContainText('已取消')
  await expect(page.getByRole('button',{name:'取消预约',exact:true})).toHaveCount(0)
})

test('urgent reply remains visible on a narrow screen with history offline', async ({page}) => {
  await page.setViewportSize({width:820,height:650})
  await page.route(url => url.pathname.startsWith('/api/'), route => {
    const req = route.request()
    const path = new URL(req.url()).pathname.slice(4)
    const json = (data:unknown) => route.fulfill({json:data})
    if (path === '/me') return json({id:'test',username:'patient@example.invalid',roles:['PATIENT']})
    if (path === '/auth/csrf') return json({token:'test'})
    if (path === '/chat/sessions' && req.method()==='POST') return json({id:'c1',title:'咨询',updatedAt:new Date().toISOString()})
    if (path.endsWith('/messages')) return json({answer:'紧急提示已返回',traceId:'test',sources:[],
      triage:{result:{requiresEmergencyCare:true,urgency:'EMERGENCY',departmentIds:[],reasons:[],missingInformation:[]}}})
    if (path.endsWith('/c1')) return route.fulfill({status:503})
    return json([])
  })
  await page.goto('/chat')
  const editor = page.getByRole('textbox',{name:'消息内容'})
  await editor.fill('测试消息')
  await editor.press('Enter')
  await expect(page.getByText('消息已发送，历史同步失败',{exact:false})).toBeVisible()
  await expect(page.getByText(/请立即拨打 120 或前往急诊/)).toBeInViewport()
  await expect(page.getByText('紧急提示已返回')).toBeVisible()
  await expect(page.getByRole('button',{name:'查询号源'})).toHaveCount(0)
})

test('older pages retain the current reading position and the last triage', async ({page},info) => {
  const now = new Date().toISOString()
  const chats = Array.from({length:60},(_,i)=>({id:'c'+i,title:'咨询记录 '+i,updatedAt:now,createdAt:now}))
  const history = Array.from({length:100},(_,i)=>({
    id:'msg'+i,role:i%2===0?'USER':'ASSISTANT',createdAt:now,content:'咨询内容 '+i,metadata:{}
  }))
  await page.route(url => url.pathname.startsWith('/api/'),route=>{
    const url = new URL(route.request().url())
    const path = url.pathname.slice(4)
    const json = (data:unknown) => route.fulfill({json:data})
    if (path === '/me') return json({id:'test',username:'patient@example.invalid',roles:['PATIENT']})
    if (path === '/departments') return json([{id:1,name:'内科',active:true}])
    if (path === '/chat/sessions') {
      expect(url.searchParams.has('recent')).toBe(true)
      return json(url.searchParams.get('before')==='c49'?chats.slice(50):chats.slice(0,50))
    }
    if (path === '/chat/sessions/c0') {
      expect(url.searchParams.has('recent')).toBe(true)
      const initial = !url.searchParams.has('before')
      if (!initial) expect(url.searchParams.get('before')).toBe('msg50')
      return json({conversation:chats[0],messages:initial?history.slice(50):history.slice(0,50),
        hasEarlier:initial,lastTriage:{createdAt:now,metadata:{triage:{result:{
          departmentIds:[1],urgency:'ROUTINE',reasons:['合成测试'],missingInformation:[],requiresEmergencyCare:false
        }}}}})
    }
    return json([])
  })
  await page.goto('/chat')
  await expect(page.getByText('咨询内容 99',{exact:true})).toBeInViewport({timeout:15000})
  await expect(page.getByText(/上次建议/)).toBeVisible()
  await page.getByRole('button',{name:'加载更早的对话'}).click()
  await expect(page.locator('.conversation-item')).toHaveCount(60)
  await page.locator('.message-list').evaluate(el=>{el.scrollTop=0})
  const first = page.getByText('咨询内容 50',{exact:true})
  const top = (await first.boundingBox())!.y
  await page.getByRole('button',{name:'加载更早的消息'}).click()
  await expect(page.locator('.message-row')).toHaveCount(100)
  await expect.poll(async()=>Math.abs((await first.boundingBox())!.y-top)).toBeLessThan(3)
  await page.screenshot({path:info.outputPath('history.png')})
})
