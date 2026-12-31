import { ManagementCaptcha } from '../model/ManagementModels';
import { ManagementSession } from '../service/ManagementSession';

@Observed
export class ManagementCaptchaState {
  challenge: ManagementCaptcha = { id: '', image: '' };
  code: string = '';
  loading: boolean = false;
  message: string = '';
  private revision: number = 0;

  async refresh(): Promise<void> {
    if (this.loading) {
      return;
    }
    const revision = ++this.revision;
    this.clear();
    this.message = '';
    this.loading = true;
    try {
      const challenge = await ManagementSession.getInstance().api.getCaptcha();
      if (revision === this.revision) {
        this.challenge = challenge;
      }
    } catch (_) {
      if (revision === this.revision) {
        this.message = '验证码加载失败，请换一张';
      }
    } finally {
      if (revision === this.revision) {
        this.loading = false;
      }
    }
  }

  clear(): void {
    this.challenge = { id: '', image: '' };
    this.code = '';
  }

  invalidate(): void {
    this.revision++;
    this.loading = false;
  }
}

@Component
export struct ManagementCaptchaField {
  @Consume private themeColor: string;
  @ObjectLink state: ManagementCaptchaState;
  @Prop disabled: boolean = false;
  onCodeEdited: () => void = (): void => {};

  build() {
    Column({ space: 6 }) {
      Text('图片验证码').fontSize(14).fontColor($r('app.color.text_secondary'))
      Row({ space: 8 }) {
        TextInput({ text: this.state.code, placeholder: '请输入验证码' })
          .accessibilityText('图片验证码输入框')
          .maxLength(5).enableAutoFill(false).height(52).fontSize(16).layoutWeight(1)
          .backgroundColor($r('app.color.page_background')).borderRadius(14)
          .enabled(!this.disabled && this.state.challenge.id.length > 0)
          .onChange((value: string): void => {
            this.state.code = value;
            if (value.length > 0) {
              this.onCodeEdited();
            }
          })
        if (this.state.challenge.id.length > 0) {
          ForEach([this.state.challenge], (challenge: ManagementCaptcha) => {
            Image(challenge.image)
              .width(112).height(48).objectFit(ImageFit.Contain)
              .backgroundColor('#FFFFFF')
              .accessibilityText('图片验证码')
              .onError((): void => {
                if (challenge.id === this.state.challenge.id && !this.disabled) {
                  this.state.clear();
                  this.state.message = '验证码图片无法显示，请换一张';
                }
              })
          }, (challenge: ManagementCaptcha): string => challenge.id)
        } else {
          Text(this.state.loading ? '加载中…' : '暂无图片')
            .width(112).height(48).fontSize(14).textAlign(TextAlign.Center)
            .fontColor($r('app.color.text_secondary'))
        }
      }.width('100%')
      Button('换一张')
        .height(48).fontColor(this.themeColor).backgroundColor(Color.Transparent)
        .accessibilityText('换一张验证码')
        .enabled(!this.state.loading && !this.disabled)
        .onClick((): void => { this.state.refresh(); })
      if (this.state.message.length > 0) {
        Text(this.state.message).fontSize(14).fontColor($r('app.color.status_failed'))
      }
    }.width('100%').alignItems(HorizontalAlign.Start)
  }
}
