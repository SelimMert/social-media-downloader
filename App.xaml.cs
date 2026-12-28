using System;
using System.Windows;
using System.Windows.Threading;

namespace MedyaIndirici
{
    public partial class App : Application
    {
        protected override void OnStartup(StartupEventArgs e)
        {
            base.OnStartup(e);
            DispatcherUnhandledException += App_DispatcherUnhandledException;
            AppDomain.CurrentDomain.UnhandledException += CurrentDomain_UnhandledException;
        }

        private void App_DispatcherUnhandledException(object sender, DispatcherUnhandledExceptionEventArgs e)
        {
            MessageBox.Show(
                "Beklenmeyen bir hata oluştu:\n" + e.Exception.Message,
                "Medya İndirici — Hata",
                MessageBoxButton.OK,
                MessageBoxImage.Warning
            );
            e.Handled = true;
        }

        private void CurrentDomain_UnhandledException(object sender, UnhandledExceptionEventArgs e)
        {
            var ex = e.ExceptionObject as Exception;
            string msg = ex != null ? ex.Message : "Bilinmeyen hata";
            MessageBox.Show(
                "Kritik hata:\n" + msg,
                "Medya İndirici — Hata",
                MessageBoxButton.OK,
                MessageBoxImage.Error
            );
        }
    }
}
